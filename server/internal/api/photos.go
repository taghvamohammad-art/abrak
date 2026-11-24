package api

import (
	"bytes"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

// Pictures in the chat. The apps shrink a photo to about 1280 px before
// sending (a few hundred KB); the server keeps the file next to the state
// under PhotoDir and deletes it with its message (only the newest 200
// messages per child are kept).
//
//	POST /api/v1/children/{id}/photos?text=…   body: the image (parent)
//	POST /api/v1/device/photos?text=…          body: the image (child)
//	GET  /api/v1/children/{id}/photos/{photo}  (parent of that child)
//	GET  /api/v1/device/photos/{photo}         (that child's phone)

const photoMaxBytes = 3 << 20

var photoTypes = map[string]bool{"image/jpeg": true, "image/png": true, "image/webp": true}

// savePhoto reads the request body, checks it is a picture and stores it.
func (s *Server) savePhoto(r *http.Request) (id, caption string, err error) {
	if s.cfg.PhotoDir == "" {
		return "", "", invalid("photos are not enabled on this server")
	}
	data, err := io.ReadAll(http.MaxBytesReader(nil, r.Body, photoMaxBytes))
	if err != nil {
		return "", "", invalid("photo too large (max 3 MB)")
	}
	if !photoTypes[http.DetectContentType(data)] {
		return "", "", invalid("not a JPEG, PNG or WebP picture")
	}
	caption = truncate(strings.TrimSpace(r.URL.Query().Get("text")), messageMaxLen)
	if err := os.MkdirAll(s.cfg.PhotoDir, 0o700); err != nil {
		return "", "", err
	}
	id = newID("pho")
	tmp := filepath.Join(s.cfg.PhotoDir, id+".tmp")
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return "", "", err
	}
	if err := os.Rename(tmp, s.photoPath(id)); err != nil {
		os.Remove(tmp)
		return "", "", err
	}
	return id, caption, nil
}

func (s *Server) photoPath(id string) string {
	return filepath.Join(s.cfg.PhotoDir, filepath.Base(id)+".img")
}

func (s *Server) removePhoto(id string) {
	if id == "" || s.cfg.PhotoDir == "" {
		return
	}
	if err := os.Remove(s.photoPath(id)); err != nil && !os.IsNotExist(err) {
		log.Printf("photo %s: %v", id, err)
	}
}

// photoOf: the photo belongs to a message of this child.
func photoOf(st *model.State, childID, photo string) bool {
	if photo == "" {
		return false
	}
	for _, m := range st.Messages {
		if m.ChildID == childID && m.Photo == photo {
			return true
		}
	}
	return false
}

func (s *Server) servePhoto(w http.ResponseWriter, r *http.Request, id string) {
	data, err := os.ReadFile(s.photoPath(id))
	if err != nil {
		writeErr(w, http.StatusNotFound, "photo not found")
		return
	}
	w.Header().Set("Content-Type", http.DetectContentType(data))
	w.Header().Set("Cache-Control", "private, max-age=31536000, immutable")
	http.ServeContent(w, r, "", time.Time{}, bytes.NewReader(data))
}

func (s *Server) handleParentPhoto(w http.ResponseWriter, r *http.Request, p model.Parent) {
	// Check the child first so nothing is stored for someone else's child.
	if err := s.st.View(func(st *model.State) error {
		_, _, err := s.threadOf(st, p, r.PathValue("id"))
		return err
	}); err != nil {
		writeStoreErr(w, err)
		return
	}
	id, caption, err := s.savePhoto(r)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.parentSend(w, r, p, caption, attachment{Photo: id})
}

func (s *Server) handleDevicePhoto(w http.ResponseWriter, r *http.Request, d model.Device) {
	id, caption, err := s.savePhoto(r)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.deviceSend(w, r, d, caption, attachment{Photo: id})
}

func (s *Server) handleParentGetPhoto(w http.ResponseWriter, r *http.Request, p model.Parent) {
	photo := r.PathValue("photo")
	err := s.st.View(func(st *model.State) error {
		thread, _, err := s.threadOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		if !photoOf(st, thread, photo) {
			return errNotFound
		}
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.servePhoto(w, r, photo)
}

func (s *Server) handleDeviceGetPhoto(w http.ResponseWriter, r *http.Request, d model.Device) {
	photo := r.PathValue("photo")
	ok := false
	s.st.View(func(st *model.State) error {
		ok = photoOf(st, d.ChildID, photo)
		return nil
	})
	if !ok {
		writeErr(w, http.StatusNotFound, "photo not found")
		return
	}
	s.servePhoto(w, r, photo)
}
