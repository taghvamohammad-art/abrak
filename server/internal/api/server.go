// Package api is the HTTP API used by the parent app ("کودک‌بان") and the
// child app ("ابرک"). See docs/PROTOCOL.md for the wire format.
package api

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"math/big"
	"net"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
	"github.com/taghvamohammad-art/abrak/server/internal/store"
	"github.com/taghvamohammad-art/abrak/server/internal/updates"
)

type Config struct {
	DefaultTimezone string
	OfflineAfter    time.Duration // alert when a device is silent this long
	// This build, for the owner's "update server" screen.
	VersionName string
	VersionCode int
	// DataDir holds the self-update binary (internal/selfupdate); empty
	// disables updating the server from the app.
	DataDir string
	// PhotoDir keeps pictures sent in the chat; empty turns photos off.
	PhotoDir string
	// TurnURLs: "turn:host:3478?transport=udp", "stun:host:3478"… for calls
	// that can't connect directly; TurnSecret is coturn's static-auth-secret.
	TurnURLs   []string
	TurnSecret string
	Now        func() time.Time
}

type Server struct {
	cfg     Config
	st      *store.Store
	hub     *Hub
	mirror  *updates.Mirror
	limiter *limiter

	calls calls // voice calls in progress (calls.go)

	syncMu   sync.Mutex    // guards syncDone
	syncDone chan struct{} // the running "check for a new server" sync, if any
	mux      *http.ServeMux
}

func New(cfg Config, st *store.Store, mirror *updates.Mirror) *Server {
	if cfg.Now == nil {
		cfg.Now = time.Now
	}
	if cfg.DefaultTimezone == "" {
		cfg.DefaultTimezone = "Asia/Tehran"
	}
	if cfg.OfflineAfter == 0 {
		cfg.OfflineAfter = 30 * time.Minute
	}
	s := &Server{cfg: cfg, st: st, hub: NewHub(), mirror: mirror, limiter: newLimiter(10, 10*time.Minute), mux: http.NewServeMux()}
	s.routes()
	return s
}

func (s *Server) Handler() http.Handler { return s.mux }

func (s *Server) routes() {
	m := s.mux
	m.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) { w.Write([]byte("ok")) })
	m.HandleFunc("GET /api/v1/time", s.handleTime)

	// Parent app.
	m.HandleFunc("POST /api/v1/parent/register", s.handleParentRegister)
	m.HandleFunc("GET /api/v1/family", s.parent(s.handleFamily))
	m.HandleFunc("GET /api/v1/server/version", s.parent(s.handleServerVersion))
	m.HandleFunc("POST /api/v1/server/update", s.parent(s.handleServerUpdate))
	m.HandleFunc("POST /api/v1/family/invite", s.parent(s.handleCreateInvite))
	m.HandleFunc("PATCH /api/v1/parent/me", s.parent(s.handleRenameMe))
	m.HandleFunc("DELETE /api/v1/parents/{id}", s.parent(s.handleDeleteParent))
	m.HandleFunc("POST /api/v1/children", s.parent(s.handleCreateChild))
	m.HandleFunc("GET /api/v1/children/{id}", s.parent(s.handleGetChild))
	m.HandleFunc("PATCH /api/v1/children/{id}", s.parent(s.handleUpdateChild))
	m.HandleFunc("PUT /api/v1/children/{id}/rules", s.parent(s.handlePutRules))
	m.HandleFunc("POST /api/v1/children/{id}/adjust", s.parent(s.handleAdjust))
	m.HandleFunc("POST /api/v1/children/{id}/free", s.parent(s.handleFree))
	m.HandleFunc("POST /api/v1/children/{id}/lock", s.parent(s.handleToggle("locked")))
	m.HandleFunc("POST /api/v1/children/{id}/internet", s.parent(s.handleToggle("internet")))
	m.HandleFunc("POST /api/v1/children/{id}/full-lock", s.parent(s.handleToggle("full_lock")))
	m.HandleFunc("GET /api/v1/children/{id}/messages", s.parent(s.handleParentMessages))
	m.HandleFunc("POST /api/v1/children/{id}/messages", s.parent(s.handleParentSend))
	m.HandleFunc("POST /api/v1/children/{id}/messages/read", s.parent(s.handleParentRead))
	m.HandleFunc("POST /api/v1/children/{id}/photos", slowUpload(s.parent(s.handleParentPhoto)))
	m.HandleFunc("GET /api/v1/children/{id}/photos/{photo}", s.parent(s.handleParentGetPhoto))
	m.HandleFunc("POST /api/v1/children/{id}/voices", slowUpload(s.parent(s.handleParentVoice)))
	m.HandleFunc("GET /api/v1/children/{id}/voices/{voice}", s.parent(s.handleParentGetVoice))
	m.HandleFunc("PATCH /api/v1/children/{id}/messages/{mid}", s.parent(s.handleParentEdit))
	m.HandleFunc("DELETE /api/v1/children/{id}/messages/{mid}", s.parent(s.handleParentDelete))
	m.HandleFunc("POST /api/v1/children/{id}/messages/{mid}/react", s.parent(s.handleParentReact))
	m.HandleFunc("POST /api/v1/children/{id}/files", slowUpload(s.parent(s.handleParentFile)))
	m.HandleFunc("GET /api/v1/children/{id}/files/{file}", s.parent(s.handleParentGetFile))
	m.HandleFunc("POST /api/v1/children/{id}/typing", s.parent(s.handleParentTyping))
	m.HandleFunc("POST /api/v1/children/{id}/pairing", s.parent(s.handleCreatePairing))
	m.HandleFunc("GET /api/v1/children/{id}/usage", s.parent(s.handleUsage))
	m.HandleFunc("DELETE /api/v1/devices/{id}", s.parent(s.handleDeleteDevice))
	m.HandleFunc("POST /api/v1/devices/{id}/update", s.parent(s.handleUpdateDevice))
	m.HandleFunc("POST /api/v1/devices/{id}/pin", s.parent(s.handleSetDevicePin))
	m.HandleFunc("POST /api/v1/children/{id}/uninstall", s.parent(s.handleUninstallApp))
	m.HandleFunc("POST /api/v1/children/{id}/locate", s.parent(s.handleLocate))
	m.HandleFunc("GET /api/v1/calls/ice", s.parent(s.handleParentICE))
	m.HandleFunc("POST /api/v1/children/{id}/calls", s.parent(s.handleParentCall))
	m.HandleFunc("POST /api/v1/parents/{id}/calls", s.parent(s.handleParentToParent))
	m.HandleFunc("POST /api/v1/calls/{id}/signal", s.parent(s.handleParentSignal))
	m.HandleFunc("GET /api/v1/requests", s.parent(s.handleListRequests))
	m.HandleFunc("POST /api/v1/requests/{id}/approve", s.parent(s.handleDecide(true)))
	m.HandleFunc("POST /api/v1/requests/{id}/deny", s.parent(s.handleDecide(false)))
	m.HandleFunc("GET /api/v1/alerts", s.parent(s.handleListAlerts))
	m.HandleFunc("POST /api/v1/alerts/{id}/ack", s.parent(s.handleAckAlert))
	m.HandleFunc("GET /api/v1/parent/events", s.parent(s.handleParentEvents))

	// Child app.
	m.HandleFunc("POST /api/v1/device/pair", s.handlePair)
	m.HandleFunc("GET /api/v1/device/policy", s.device(s.handlePolicy))
	m.HandleFunc("POST /api/v1/device/heartbeat", s.device(s.handleHeartbeat))
	m.HandleFunc("POST /api/v1/device/requests", s.device(s.handleDeviceRequest))
	m.HandleFunc("POST /api/v1/device/alerts", s.device(s.handleDeviceAlert))
	m.HandleFunc("PUT /api/v1/device/apps", s.device(s.handleDeviceApps))
	m.HandleFunc("GET /api/v1/device/events", s.device(s.handleDeviceEvents))
	m.HandleFunc("GET /api/v1/device/messages", s.device(s.handleDeviceMessages))
	m.HandleFunc("POST /api/v1/device/messages", s.device(s.handleDeviceSend))
	m.HandleFunc("POST /api/v1/device/messages/read", s.device(s.handleDeviceRead))
	m.HandleFunc("POST /api/v1/device/photos", slowUpload(s.device(s.handleDevicePhoto)))
	m.HandleFunc("POST /api/v1/device/location", s.device(s.handleDeviceLocation))
	m.HandleFunc("GET /api/v1/device/calls/ice", s.device(s.handleDeviceICE))
	m.HandleFunc("POST /api/v1/device/calls", s.device(s.handleDeviceCall))
	m.HandleFunc("POST /api/v1/device/calls/{id}/signal", s.device(s.handleDeviceSignal))
	m.HandleFunc("GET /api/v1/device/photos/{photo}", s.device(s.handleDeviceGetPhoto))
	m.HandleFunc("POST /api/v1/device/voices", slowUpload(s.device(s.handleDeviceVoice)))
	m.HandleFunc("GET /api/v1/device/voices/{voice}", s.device(s.handleDeviceGetVoice))
	m.HandleFunc("PATCH /api/v1/device/messages/{mid}", s.device(s.handleDeviceEdit))
	m.HandleFunc("DELETE /api/v1/device/messages/{mid}", s.device(s.handleDeviceDelete))
	m.HandleFunc("POST /api/v1/device/messages/{mid}/react", s.device(s.handleDeviceReact))
	m.HandleFunc("POST /api/v1/device/files", slowUpload(s.device(s.handleDeviceFile)))
	m.HandleFunc("GET /api/v1/device/files/{file}", s.device(s.handleDeviceGetFile))
	m.HandleFunc("POST /api/v1/device/typing", s.device(s.handleDeviceTyping))

	// Updates (public; the index is signed and files are content-addressed).
	if s.mirror != nil {
		m.HandleFunc("GET /updates/index.json", s.mirror.ServeIndex)
		m.HandleFunc("GET /updates/files/{sha}", s.mirror.ServeFile)
	}
}

// EnsureSetupCode creates a one-time setup code while no parent exists and
// returns it (empty once a parent registered).
func (s *Server) EnsureSetupCode() (string, error) {
	var code string
	err := s.st.Update(func(st *model.State) error {
		if len(st.Parents) > 0 {
			st.SetupCode = ""
			return nil
		}
		if st.SetupCode == "" {
			st.SetupCode = randomDigits(8)
		}
		code = st.SetupCode
		return nil
	})
	return code, err
}

// RunMonitor prunes expired pairing codes. (A phone going quiet is not an
// alert: parents found the offline/back-online notices noisy.)
func (s *Server) RunMonitor(ctx context.Context) {
	t := time.NewTicker(time.Minute)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
			s.monitorOnce()
		}
	}
}

func (s *Server) monitorOnce() {
	now := s.cfg.Now()
	s.limiter.prune(now)
	err := s.st.Update(func(st *model.State) error {
		for code, p := range st.Pairings {
			if now.After(p.Expires) {
				delete(st.Pairings, code)
			}
		}
		return nil
	})
	if err != nil {
		log.Printf("monitor: %v", err)
	}
}

// ---- auth ----

type ctxKey int

const (
	keyParent ctxKey = iota
	keyDevice
)

func hashToken(tok string) string {
	h := sha256.Sum256([]byte(tok))
	return hex.EncodeToString(h[:])
}

func newToken() string {
	b := make([]byte, 32)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return hex.EncodeToString(b)
}

func newID(prefix string) string {
	b := make([]byte, 8)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return prefix + "_" + hex.EncodeToString(b)
}

func randomDigits(n int) string {
	var sb strings.Builder
	for i := 0; i < n; i++ {
		d, err := rand.Int(rand.Reader, big.NewInt(10))
		if err != nil {
			panic(err)
		}
		sb.WriteByte(byte('0' + d.Int64()))
	}
	return sb.String()
}

func bearer(r *http.Request) string {
	h := r.Header.Get("Authorization")
	if t, ok := strings.CutPrefix(h, "Bearer "); ok {
		return strings.TrimSpace(t)
	}
	// EventSource-style clients may not set headers.
	return r.URL.Query().Get("access_token")
}

func (s *Server) parent(h func(w http.ResponseWriter, r *http.Request, p model.Parent)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		tok := bearer(r)
		if tok == "" {
			writeErr(w, http.StatusUnauthorized, "missing token")
			return
		}
		th := hashToken(tok)
		var found *model.Parent
		s.st.View(func(st *model.State) error {
			for _, p := range st.Parents {
				if subtle.ConstantTimeCompare([]byte(p.TokenHash), []byte(th)) == 1 {
					cp := *p
					found = &cp
				}
			}
			return nil
		})
		if found == nil {
			writeErr(w, http.StatusUnauthorized, "invalid token")
			return
		}
		h(w, r, *found)
	}
}

func (s *Server) device(h func(w http.ResponseWriter, r *http.Request, d model.Device)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		tok := bearer(r)
		if tok == "" {
			writeErr(w, http.StatusUnauthorized, "missing token")
			return
		}
		th := hashToken(tok)
		var found *model.Device
		s.st.View(func(st *model.State) error {
			for _, d := range st.Devices {
				if subtle.ConstantTimeCompare([]byte(d.TokenHash), []byte(th)) == 1 {
					cp := *d
					found = &cp
				}
			}
			return nil
		})
		if found == nil {
			// 401 tells the child app it was unpaired (e.g. parent removed it).
			writeErr(w, http.StatusUnauthorized, "invalid token")
			return
		}
		h(w, r, *found)
	}
}

// slowUpload lets an upload take longer than the server's 30 s read
// timeout: a 25 MB file, or even a photo, over a weak mobile line in Iran
// needs minutes, and was being cut off half-way.
func slowUpload(h http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if err := http.NewResponseController(w).SetReadDeadline(time.Now().Add(15 * time.Minute)); err != nil && !errors.Is(err, http.ErrNotSupported) {
			log.Printf("upload deadline: %v", err)
		}
		h(w, r)
	}
}

// ---- helpers ----

type apiError struct {
	Error string `json:"error"`
}

var errNotFound = errors.New("not found")

// errForbidden: allowed only for the family's admin (its first parent).
var errForbidden = errors.New("only the family admin may do this")

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(v)
}

func writeErr(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, apiError{Error: msg})
}

func writeStoreErr(w http.ResponseWriter, err error) {
	var ve validationError
	switch {
	case errors.Is(err, errNotFound):
		writeErr(w, http.StatusNotFound, "not found")
	case errors.Is(err, errForbidden):
		writeErr(w, http.StatusForbidden, err.Error())
	case errors.As(err, &ve):
		writeErr(w, http.StatusBadRequest, ve.msg)
	default:
		log.Printf("internal error: %v", err)
		writeErr(w, http.StatusInternalServerError, "internal error")
	}
}

type validationError struct{ msg string }

func (e validationError) Error() string { return e.msg }

func invalid(format string, a ...any) error { return validationError{fmt.Sprintf(format, a...)} }

func readJSON(r *http.Request, v any) error {
	dec := json.NewDecoder(http.MaxBytesReader(nil, r.Body, 1<<20))
	if err := dec.Decode(v); err != nil {
		return invalid("invalid JSON: %v", err)
	}
	return nil
}

func clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func addAlert(st *model.State, now time.Time, childID, deviceID, typ, detail string) *model.Alert {
	a := &model.Alert{ID: newID("al"), ChildID: childID, DeviceID: deviceID, Type: typ, Detail: detail, Created: now}
	st.Alerts[a.ID] = a
	// Keep the newest 500 alerts.
	if len(st.Alerts) > 500 {
		var oldest *model.Alert
		for _, x := range st.Alerts {
			if oldest == nil || x.Created.Before(oldest.Created) {
				oldest = x
			}
		}
		delete(st.Alerts, oldest.ID)
	}
	return a
}

// ---- brute-force limiter for setup and pairing codes ----

type limiter struct {
	mu     sync.Mutex
	max    int
	window time.Duration
	hits   map[string][]time.Time
}

func newLimiter(max int, window time.Duration) *limiter {
	return &limiter{max: max, window: window, hits: map[string][]time.Time{}}
}

// prune forgets addresses with no tries left in the window.
func (l *limiter) prune(now time.Time) {
	l.mu.Lock()
	defer l.mu.Unlock()
	for k, ts := range l.hits {
		if len(ts) == 0 || now.Sub(ts[len(ts)-1]) >= l.window {
			delete(l.hits, k)
		}
	}
}

func (l *limiter) allow(key string, now time.Time) bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	var keep []time.Time
	for _, t := range l.hits[key] {
		if now.Sub(t) < l.window {
			keep = append(keep, t)
		}
	}
	if len(keep) >= l.max {
		l.hits[key] = keep
		return false
	}
	l.hits[key] = append(keep, now)
	return true
}
