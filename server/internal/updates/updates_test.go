package updates

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"

	"github.com/taghvamohammad-art/abrak/server/internal/signed"
)

func TestMirrorSyncVerifiesAndServes(t *testing.T) {
	pub, priv, _ := signed.GenerateKey()
	apk := []byte("fake apk bytes")
	sum := sha256.Sum256(apk)
	sha := hex.EncodeToString(sum[:])

	var index []byte
	src := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/index.json":
			w.Write(index)
		case "/kid.apk":
			w.Write(apk)
		default:
			http.NotFound(w, r)
		}
	}))
	defer src.Close()

	mk := func(issued int64, fileSHA string) []byte {
		ix := Index{V: 1, IssuedAt: issued, Apps: map[string]Release{
			"ir.abrak.kid": {VersionCode: 2, APK: File{URL: src.URL + "/kid.apk", SHA256: fileSHA, Size: int64(len(apk))}},
		}}
		p, _ := json.Marshal(ix)
		b, _ := json.Marshal(signed.Sign(priv, p))
		return b
	}

	dir := t.TempDir()
	m := &Mirror{Dir: dir, Source: src.URL + "/index.json", Pub: pub}
	if err := m.Load(); err != nil {
		t.Fatal(err)
	}

	// Wrong hash: nothing is published.
	index = mk(100, hex.EncodeToString(make([]byte, 32)))
	if err := m.Sync(context.Background()); err == nil {
		t.Fatal("expected hash mismatch")
	}
	if _, err := os.Stat(filepath.Join(dir, "index.json")); err == nil {
		t.Fatal("index published despite bad file")
	}

	index = mk(100, sha)
	if err := m.Sync(context.Background()); err != nil {
		t.Fatal(err)
	}
	// Rollback refused.
	index = mk(50, sha)
	if err := m.Sync(context.Background()); err == nil {
		t.Fatal("expected rollback refusal")
	}
	// Forged signature refused.
	_, other, _ := signed.GenerateKey()
	p, _ := json.Marshal(Index{V: 1, IssuedAt: 200})
	index, _ = json.Marshal(signed.Sign(other, p))
	if err := m.Sync(context.Background()); err == nil {
		t.Fatal("expected bad signature")
	}

	mux := http.NewServeMux()
	mux.HandleFunc("GET /updates/index.json", m.ServeIndex)
	mux.HandleFunc("GET /updates/files/{sha}", m.ServeFile)
	srv := httptest.NewServer(mux)
	defer srv.Close()
	resp, err := http.Get(srv.URL + "/updates/files/" + sha)
	if err != nil || resp.StatusCode != 200 {
		t.Fatalf("serve file: %v %v", err, resp)
	}
	resp, _ = http.Get(srv.URL + "/updates/files/../../etc/passwd")
	if resp.StatusCode == 200 {
		t.Fatal("path traversal")
	}

	// Reload from disk.
	m2 := &Mirror{Dir: dir, Pub: pub}
	if err := m2.Load(); err != nil || m2.issuedAt != 100 {
		t.Fatalf("reload %v %d", err, m2.issuedAt)
	}
}

func TestSignedRoundTrip(t *testing.T) {
	pub, priv, _ := signed.GenerateKey()
	env := signed.Sign(priv, []byte(`{"a":1}`))
	if _, err := signed.Verify(env, pub); err != nil {
		t.Fatal(err)
	}
	env.Payload = "eyJhIjoyfQ==" // {"a":2}
	if _, err := signed.Verify(env, pub); err == nil {
		t.Fatal("tampered payload accepted")
	}
	k, _ := signed.DecodePrivate(signed.EncodePrivate(priv))
	if !k.Equal(priv) {
		t.Fatal("key encode round trip")
	}
}
