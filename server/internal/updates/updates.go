// Package updates defines the signed update index and the mirror that keeps
// a verified copy of it (and every APK/patch it references) on the server,
// so phones can update even when GitHub is slow or unreachable from Iran.
package updates

import (
	"context"
	"crypto/ed25519"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sync"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/signed"
)

// Index is the signed payload. One entry per app package.
type Index struct {
	V        int                `json:"v"`
	IssuedAt int64              `json:"issued_at"`
	Apps     map[string]Release `json:"apps"`
}

type Release struct {
	VersionCode int     `json:"version_code"`
	VersionName string  `json:"version_name"`
	MinSDK      int     `json:"min_sdk"`
	Notes       string  `json:"notes,omitempty"`
	APK         File    `json:"apk"`
	Patches     []Patch `json:"patches"`
}

type File struct {
	URL    string `json:"url"`
	SHA256 string `json:"sha256"`
	Size   int64  `json:"size"`
}

// Patch is a bsdiff (BSDIFF40) patch from an older installed APK, identified
// by version code AND exact APK hash, to Release.APK.
type Patch struct {
	FromVersionCode int    `json:"from_version_code"`
	FromSHA256      string `json:"from_sha256"`
	File
}

func ParseIndex(payload []byte) (*Index, error) {
	var ix Index
	if err := json.Unmarshal(payload, &ix); err != nil {
		return nil, err
	}
	if ix.V != 1 {
		return nil, fmt.Errorf("unsupported index version %d", ix.V)
	}
	if ix.Apps == nil {
		ix.Apps = map[string]Release{}
	}
	return &ix, nil
}

func (ix *Index) Files() []File {
	var fs []File
	for _, r := range ix.Apps {
		fs = append(fs, r.APK)
		for _, p := range r.Patches {
			fs = append(fs, p.File)
		}
	}
	return fs
}

var shaRe = regexp.MustCompile(`^[0-9a-f]{64}$`)

// Mirror keeps dir/index.json and dir/files/<sha256>.
type Mirror struct {
	syncMu   sync.Mutex // one Sync at a time
	Dir      string
	Source   string // URL of the signed index on GitHub; empty = serve local copy only
	Pub      ed25519.PublicKey
	Interval time.Duration
	Client   *http.Client

	mu       sync.RWMutex
	envelope []byte
	issuedAt int64
	index    *Index
}

// Release returns the current entry for app and the path of its file in the
// mirror (empty if the file isn't here yet).
func (m *Mirror) Release(app string) (Release, string, bool) {
	m.mu.RLock()
	ix := m.index
	m.mu.RUnlock()
	if ix == nil {
		return Release{}, "", false
	}
	r, ok := ix.Apps[app]
	if !ok {
		return Release{}, "", false
	}
	p := m.filePath(r.APK.SHA256)
	if _, err := os.Stat(p); err != nil {
		p = ""
	}
	return r, p, true
}

func (m *Mirror) indexPath() string { return filepath.Join(m.Dir, "index.json") }
func (m *Mirror) filePath(sha string) string {
	return filepath.Join(m.Dir, "files", sha)
}

// Load reads and verifies any index already on disk.
func (m *Mirror) Load() error {
	if err := os.MkdirAll(filepath.Join(m.Dir, "files"), 0o755); err != nil {
		return err
	}
	b, err := os.ReadFile(m.indexPath())
	if errors.Is(err, os.ErrNotExist) {
		return nil
	} else if err != nil {
		return err
	}
	ix, err := m.verify(b)
	if err != nil {
		return fmt.Errorf("local update index: %w", err)
	}
	m.mu.Lock()
	m.envelope, m.issuedAt, m.index = b, ix.IssuedAt, ix
	m.mu.Unlock()
	return nil
}

func (m *Mirror) verify(b []byte) (*Index, error) {
	if m.Pub == nil {
		return nil, errors.New("no update public key configured")
	}
	env, err := signed.ParseEnvelope(b)
	if err != nil {
		return nil, err
	}
	payload, err := signed.Verify(env, m.Pub)
	if err != nil {
		return nil, err
	}
	return ParseIndex(payload)
}

// Run syncs periodically until ctx ends.
func (m *Mirror) Run(ctx context.Context) {
	if m.Source == "" {
		return
	}
	if m.Interval <= 0 {
		// Only the small signed index is fetched when nothing changed.
		m.Interval = 5 * time.Minute
	}
	t := time.NewTicker(m.Interval)
	defer t.Stop()
	for {
		if err := m.Sync(ctx); err != nil {
			log.Printf("update mirror: %v", err)
		}
		select {
		case <-ctx.Done():
			return
		case <-t.C:
		}
	}
}

// Sync fetches the source index once. A new index is published only after
// every file it references is downloaded and its hash verified.
func (m *Mirror) Sync(ctx context.Context) error {
	// One sync at a time: the periodic one and an owner's "check now" used
	// to download the same file into the same temp name, and whichever
	// finished or gave up first pulled it from under the other.
	m.syncMu.Lock()
	defer m.syncMu.Unlock()
	c := m.Client
	if c == nil {
		c = &http.Client{Timeout: 10 * time.Minute}
	}
	b, err := get(ctx, c, m.Source, 1<<20)
	if err != nil {
		return fmt.Errorf("fetch index: %w", err)
	}
	ix, err := m.verify(b)
	if err != nil {
		return fmt.Errorf("verify index: %w", err)
	}
	m.mu.RLock()
	cur := m.issuedAt
	m.mu.RUnlock()
	if ix.IssuedAt < cur {
		return fmt.Errorf("refusing older index (issued %d < current %d)", ix.IssuedAt, cur)
	}
	if ix.IssuedAt == cur {
		return nil
	}
	keep := map[string]bool{}
	for _, f := range ix.Files() {
		if !shaRe.MatchString(f.SHA256) {
			return fmt.Errorf("bad sha256 %q in index", f.SHA256)
		}
		keep[f.SHA256] = true
		if err := m.fetchFile(ctx, c, f); err != nil {
			return fmt.Errorf("file %s: %w", f.URL, err)
		}
	}
	tmp := m.indexPath() + ".tmp"
	if err := os.WriteFile(tmp, b, 0o644); err != nil {
		return err
	}
	if err := os.Rename(tmp, m.indexPath()); err != nil {
		return err
	}
	m.mu.Lock()
	m.envelope, m.issuedAt, m.index = b, ix.IssuedAt, ix
	m.mu.Unlock()
	// Remove files no longer referenced.
	ents, _ := os.ReadDir(filepath.Join(m.Dir, "files"))
	for _, e := range ents {
		if !keep[e.Name()] {
			os.Remove(filepath.Join(m.Dir, "files", e.Name()))
		}
	}
	log.Printf("update mirror: synced index issued_at=%d (%d files)", ix.IssuedAt, len(keep))
	return nil
}

func (m *Mirror) fetchFile(ctx context.Context, c *http.Client, f File) error {
	dst := m.filePath(f.SHA256)
	if _, err := os.Stat(dst); err == nil {
		return nil
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, f.URL, nil)
	if err != nil {
		return err
	}
	resp, err := c.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	out, err := os.CreateTemp(filepath.Dir(dst), f.SHA256+".*.part")
	if err != nil {
		return err
	}
	tmp := out.Name()
	h := sha256.New()
	n, err := io.Copy(io.MultiWriter(out, h), io.LimitReader(resp.Body, 200<<20))
	out.Close()
	if err != nil {
		os.Remove(tmp)
		return err
	}
	if got := hex.EncodeToString(h.Sum(nil)); got != f.SHA256 || (f.Size > 0 && n != f.Size) {
		os.Remove(tmp)
		return fmt.Errorf("hash/size mismatch (got %s, %d bytes)", got, n)
	}
	return os.Rename(tmp, dst)
}

func get(ctx context.Context, c *http.Client, url string, limit int64) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return nil, err
	}
	resp, err := c.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	return io.ReadAll(io.LimitReader(resp.Body, limit))
}

// ServeIndex serves the signed envelope exactly as published.
func (m *Mirror) ServeIndex(w http.ResponseWriter, r *http.Request) {
	m.mu.RLock()
	b := m.envelope
	m.mu.RUnlock()
	if b == nil {
		http.Error(w, "no update index", http.StatusNotFound)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-cache")
	w.Write(b)
}

// ServeFile serves a cached file by its SHA-256. Range requests are
// supported (http.ServeContent) so phones can resume interrupted downloads.
func (m *Mirror) ServeFile(w http.ResponseWriter, r *http.Request) {
	sha := r.PathValue("sha")
	if !shaRe.MatchString(sha) {
		http.NotFound(w, r)
		return
	}
	f, err := os.Open(m.filePath(sha))
	if err != nil {
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
	http.ServeContent(w, r, sha, st.ModTime(), f)
}
