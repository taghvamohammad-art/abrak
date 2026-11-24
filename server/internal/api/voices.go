package api

import (
	"bytes"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

// Voice messages in the chat: AAC in an MP4 (.m4a) container, recorded by the
// apps (hold the mic button). Stored like photos, next to the state under
// PhotoDir, and deleted with their message.
//
//	POST /api/v1/children/{id}/voices?ms=…   body: the recording (parent)
//	POST /api/v1/device/voices?ms=…          body: the recording (child)
//	GET  /api/v1/children/{id}/voices/{voice}
//	GET  /api/v1/device/voices/{voice}

const (
	voiceMaxBytes = 2 << 20 // ~5 minutes at 48 kbit/s
	voiceMaxMs    = 5 * 60 * 1000
)

func (s *Server) saveVoice(r *http.Request) (attachment, error) {
	if s.cfg.PhotoDir == "" {
		return attachment{}, invalid("voice messages are not enabled on this server")
	}
	ms, _ := strconv.Atoi(r.URL.Query().Get("ms"))
	if ms < 300 || ms > voiceMaxMs {
		return attachment{}, invalid("voice length must be 0.3 s .. 5 min")
	}
	data, err := io.ReadAll(http.MaxBytesReader(nil, r.Body, voiceMaxBytes))
	if err != nil {
		return attachment{}, invalid("voice message too large (max 2 MB)")
	}
	// An MP4 file: a box size, then "ftyp".
	if len(data) < 12 || string(data[4:8]) != "ftyp" {
		return attachment{}, invalid("not an MP4/M4A recording")
	}
	if err := os.MkdirAll(s.cfg.PhotoDir, 0o700); err != nil {
		return attachment{}, err
	}
	id := newID("voi")
	tmp := filepath.Join(s.cfg.PhotoDir, id+".tmp")
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return attachment{}, err
	}
	if err := os.Rename(tmp, s.photoPath(id)); err != nil {
		os.Remove(tmp)
		return attachment{}, err
	}
	return attachment{Voice: id, VoiceMs: ms}, nil
}

// voiceOf: the recording belongs to a message of this child.
func voiceOf(st *model.State, childID, voice string) bool {
	if voice == "" {
		return false
	}
	for _, m := range st.Messages {
		if m.ChildID == childID && m.Voice == voice {
			return true
		}
	}
	return false
}

func (s *Server) serveVoice(w http.ResponseWriter, r *http.Request, id string) {
	data, err := os.ReadFile(s.photoPath(id))
	if err != nil {
		writeErr(w, http.StatusNotFound, "voice message not found")
		return
	}
	w.Header().Set("Content-Type", "audio/mp4")
	w.Header().Set("Cache-Control", "private, max-age=31536000, immutable")
	http.ServeContent(w, r, "", time.Time{}, bytes.NewReader(data))
}

func (s *Server) handleParentVoice(w http.ResponseWriter, r *http.Request, p model.Parent) {
	if err := s.st.View(func(st *model.State) error {
		_, _, err := s.threadOf(st, p, r.PathValue("id"))
		return err
	}); err != nil {
		writeStoreErr(w, err)
		return
	}
	att, err := s.saveVoice(r)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.parentSend(w, r, p, "", att)
}

func (s *Server) handleDeviceVoice(w http.ResponseWriter, r *http.Request, d model.Device) {
	att, err := s.saveVoice(r)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.deviceSend(w, r, d, "", att)
}

func (s *Server) handleParentGetVoice(w http.ResponseWriter, r *http.Request, p model.Parent) {
	voice := r.PathValue("voice")
	err := s.st.View(func(st *model.State) error {
		thread, _, err := s.threadOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		if !voiceOf(st, thread, voice) {
			return errNotFound
		}
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.serveVoice(w, r, voice)
}

func (s *Server) handleDeviceGetVoice(w http.ResponseWriter, r *http.Request, d model.Device) {
	voice := r.PathValue("voice")
	ok := false
	s.st.View(func(st *model.State) error {
		ok = voiceOf(st, d.ChildID, voice)
		return nil
	})
	if !ok {
		writeErr(w, http.StatusNotFound, "voice message not found")
		return
	}
	s.serveVoice(w, r, voice)
}
