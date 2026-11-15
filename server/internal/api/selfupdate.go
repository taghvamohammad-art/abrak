package api

import (
	"context"
	"log"
	"net/http"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
	"github.com/taghvamohammad-art/abrak/server/internal/selfupdate"
)

// ServerApp is the server's entry in the signed update index.
const ServerApp = "ir.abrak.server"

type serverVersion struct {
	Version     string `json:"version"`
	VersionCode int    `json:"version_code"`
	// Newer server published in the update index (nil when up to date).
	Available *struct {
		VersionName string `json:"version_name"`
		VersionCode int    `json:"version_code"`
		Notes       string `json:"notes,omitempty"`
	} `json:"available"`
	CanUpdate bool `json:"can_update"`
}

func (s *Server) serverVersion() serverVersion {
	v := serverVersion{Version: s.cfg.VersionName, VersionCode: s.cfg.VersionCode, CanUpdate: s.mirror != nil && s.cfg.DataDir != ""}
	if s.mirror != nil {
		if r, _, ok := s.mirror.Release(ServerApp); ok && r.VersionCode > s.cfg.VersionCode {
			v.Available = &struct {
				VersionName string `json:"version_name"`
				VersionCode int    `json:"version_code"`
				Notes       string `json:"notes,omitempty"`
			}{r.VersionName, r.VersionCode, r.Notes}
		}
	}
	return v
}

// GET /api/v1/server/version[?check=1] — server owner only. check=1 syncs
// the update index first instead of waiting for the next periodic sync.
func (s *Server) handleServerVersion(w http.ResponseWriter, r *http.Request, p model.Parent) {
	if !p.Owner {
		writeErr(w, http.StatusForbidden, "server owner only")
		return
	}
	if r.URL.Query().Get("check") == "1" && s.mirror != nil && s.mirror.Source != "" {
		// The sync also downloads the new files, which can take minutes on a
		// slow link: run it on its own (not tied to this request, so the app
		// giving up doesn't cancel it) and answer after at most 20 seconds.
		done := s.syncInBackground()
		select {
		case <-done:
		case <-time.After(20 * time.Second):
		case <-r.Context().Done():
		}
	}
	writeJSON(w, http.StatusOK, s.serverVersion())
}

// syncInBackground starts one update-index sync (or joins the running one)
// and returns a channel closed when it ends.
func (s *Server) syncInBackground() <-chan struct{} {
	s.syncMu.Lock()
	defer s.syncMu.Unlock()
	if s.syncDone != nil {
		return s.syncDone
	}
	done := make(chan struct{})
	s.syncDone = done
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Minute)
		defer cancel()
		if err := s.mirror.Sync(ctx); err != nil {
			log.Printf("server version check: %v", err)
		}
		s.syncMu.Lock()
		s.syncDone = nil
		s.syncMu.Unlock()
		close(done)
	}()
	return done
}

// POST /api/v1/server/update — server owner only. Installs the newer server
// from the update mirror (hash-checked against the signed index) and restarts
// into it a moment after answering 202. Clients see a short disconnect.
func (s *Server) handleServerUpdate(w http.ResponseWriter, r *http.Request, p model.Parent) {
	if !p.Owner {
		writeErr(w, http.StatusForbidden, "server owner only")
		return
	}
	if s.mirror == nil || s.cfg.DataDir == "" {
		writeErr(w, http.StatusConflict, "updating from the app is not enabled on this server")
		return
	}
	rel, path, ok := s.mirror.Release(ServerApp)
	if !ok || rel.VersionCode <= s.cfg.VersionCode {
		writeErr(w, http.StatusConflict, "no newer server version")
		return
	}
	if path == "" {
		writeErr(w, http.StatusServiceUnavailable, "the new version is still downloading; try again in a few minutes")
		return
	}
	if err := selfupdate.Install(s.cfg.DataDir, path, rel.APK.SHA256, selfupdate.Meta{Code: rel.VersionCode, Name: rel.VersionName}); err != nil {
		log.Printf("server update: install: %v", err)
		writeErr(w, http.StatusInternalServerError, "install failed")
		return
	}
	log.Printf("server update: %s -> %s, restarting", s.cfg.VersionName, rel.VersionName)
	writeJSON(w, http.StatusAccepted, map[string]any{"version": rel.VersionName, "version_code": rel.VersionCode})
	if f, ok := w.(http.Flusher); ok {
		f.Flush()
	}
	go func() {
		time.Sleep(time.Second)
		// Under the store's read lock, so no state write is cut in half.
		s.st.View(func(*model.State) error {
			if err := selfupdate.Restart(s.cfg.DataDir); err != nil {
				log.Printf("server update: restart: %v", err)
			}
			return nil
		})
	}()
}
