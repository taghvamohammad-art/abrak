package api

import (
	"io"
	"mime"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

// The rest of a full messenger, for both the child's chat and the parents'
// own chat:
//
//	PATCH  …/messages/{mid}        {text}   edit your own text message
//	DELETE …/messages/{mid}                 delete your own message, for everyone
//	POST   …/messages/{mid}/react  {emoji}  react ("" takes your reaction back)
//	POST   …/files?name=…&reply_to=…        body: a file or a video (≤ 25 MB)
//	GET    …/files/{file}
//	POST   …/typing                         "is typing…" for the other side (not stored)
//
// "…" is /api/v1/children/{id} for a parent ({id} = "parents" for the
// parents' chat) and /api/v1/device for the child's phone. Every change is
// announced like a new message, so both apps simply reload the chat.

const (
	fileMaxBytes = 25 << 20
	emojiMaxLen  = 16
)

// who identifies a writer for edit/delete/reactions: "child" or a parent's id.
type who struct {
	child    bool
	parentID string
}

func (w who) key() string {
	if w.child {
		return "child"
	}
	return w.parentID
}

// owns: this message is theirs to edit or delete.
func (w who) owns(m *model.Message) bool {
	if w.child {
		return m.From == "child"
	}
	// Messages from before parent_id existed: any parent of the family.
	return m.From == "parent" && (m.ParentID == w.parentID || m.ParentID == "")
}

// chatChange is one edit / delete / reaction on a message of thread.
type chatChange func(st *model.State, m *model.Message) error

// changeMessage runs fn on message mid of the thread, then tells both sides.
func (s *Server) changeMessage(w http.ResponseWriter, thread, familyID, event string, devices []string, mid string, fn chatChange) {
	var out model.Message
	var dropped []string
	err := s.st.Update(func(st *model.State) error {
		m := st.Messages[mid]
		if m == nil || m.ChildID != thread {
			return errNotFound
		}
		before := []string{m.Photo, m.Voice, m.File}
		if err := fn(st, m); err != nil {
			return err
		}
		if m.Deleted {
			dropped = before
		}
		out = *m
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	for _, f := range dropped {
		s.removePhoto(f)
	}
	s.announce(familyID, event, devices)
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) announce(familyID, event string, devices []string) {
	for _, d := range devices {
		s.hub.PublishDevice(d, Event{Type: "message"})
	}
	s.hub.PublishFamily(familyID, Event{Type: "message", ChildID: event})
}

func editFn(by who, r *http.Request) (chatChange, error) {
	text, _, err := readText(r)
	if err != nil {
		return nil, err
	}
	return func(st *model.State, m *model.Message) error {
		if !by.owns(m) {
			return errForbidden
		}
		if m.Deleted || m.Photo != "" || m.Voice != "" || m.File != "" {
			return invalid("only a text message can be edited")
		}
		if m.Text != text {
			m.Text = text
			m.Edited = true
		}
		return nil
	}, nil
}

func deleteFn(by who) chatChange {
	return func(st *model.State, m *model.Message) error {
		if !by.owns(m) {
			return errForbidden
		}
		m.Deleted = true
		m.Text, m.Photo, m.Voice, m.File = "", "", "", ""
		m.VoiceMs, m.FileName, m.FileSize, m.FileMime = 0, "", 0, ""
		m.Reactions = nil
		m.Edited = false
		return nil
	}
}

func reactFn(by who, r *http.Request) (chatChange, error) {
	var in struct {
		Emoji string `json:"emoji"`
	}
	if err := readJSON(r, &in); err != nil {
		return nil, err
	}
	e := strings.TrimSpace(in.Emoji)
	if len(e) > emojiMaxLen || !utf8.ValidString(e) {
		return nil, invalid("emoji too long")
	}
	return func(st *model.State, m *model.Message) error {
		if m.Deleted {
			return invalid("message deleted")
		}
		if e == "" {
			delete(m.Reactions, by.key())
			if len(m.Reactions) == 0 {
				m.Reactions = nil
			}
			return nil
		}
		if m.Reactions == nil {
			m.Reactions = map[string]string{}
		}
		m.Reactions[by.key()] = e
		return nil
	}, nil
}

// saveFile stores the request body as a chat file (a document or a video).
func (s *Server) saveFile(r *http.Request) (attachment, error) {
	if s.cfg.PhotoDir == "" {
		return attachment{}, invalid("files are not enabled on this server")
	}
	data, err := io.ReadAll(http.MaxBytesReader(nil, r.Body, fileMaxBytes))
	if err != nil {
		return attachment{}, invalid("file too large (max 25 MB)")
	}
	if len(data) == 0 {
		return attachment{}, invalid("empty file")
	}
	name := filepath.Base(strings.TrimSpace(r.URL.Query().Get("name")))
	if name == "." || name == "/" || name == "" {
		name = "file"
	}
	name = truncate(name, 120)
	typ := r.Header.Get("Content-Type")
	if mt, _, err := mime.ParseMediaType(typ); err != nil || mt == "" || mt == "application/octet-stream" {
		typ = http.DetectContentType(data)
		if t := mime.TypeByExtension(strings.ToLower(filepath.Ext(name))); t != "" {
			typ = t
		}
	} else {
		typ = mt
	}
	if err := os.MkdirAll(s.cfg.PhotoDir, 0o700); err != nil {
		return attachment{}, err
	}
	id := newID("fil")
	tmp := filepath.Join(s.cfg.PhotoDir, id+".tmp")
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return attachment{}, err
	}
	if err := os.Rename(tmp, s.photoPath(id)); err != nil {
		os.Remove(tmp)
		return attachment{}, err
	}
	return attachment{File: id, FileName: name, FileSize: int64(len(data)), FileMime: typ}, nil
}

// fileOf finds the message carrying file in thread.
func fileOf(st *model.State, thread, file string) *model.Message {
	if file == "" {
		return nil
	}
	for _, m := range st.Messages {
		if m.ChildID == thread && m.File == file {
			return m
		}
	}
	return nil
}

func (s *Server) serveFile(w http.ResponseWriter, r *http.Request, m model.Message) {
	f, err := os.Open(s.photoPath(m.File))
	if err != nil {
		writeErr(w, http.StatusNotFound, "file not found")
		return
	}
	defer f.Close()
	typ := m.FileMime
	if typ == "" {
		typ = "application/octet-stream"
	}
	w.Header().Set("Content-Type", typ)
	w.Header().Set("Content-Disposition", mime.FormatMediaType("attachment", map[string]string{"filename": m.FileName}))
	w.Header().Set("Cache-Control", "private, max-age=31536000, immutable")
	// Seekable: a video can start playing before it is all downloaded.
	http.ServeContent(w, r, "", time.Time{}, f)
}

// ---- parent side ----

// parentThread resolves {id} and returns what changes need to announce.
func (s *Server) parentThread(r *http.Request, p model.Parent) (thread, event string, devices []string, err error) {
	err = s.st.View(func(st *model.State) error {
		t, parents, err := s.threadOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		thread = t
		if parents {
			event = parentsThread
		} else {
			event = t
			devices = s.childDevices(st, t)
		}
		return nil
	})
	return
}

func (s *Server) handleParentEdit(w http.ResponseWriter, r *http.Request, p model.Parent) {
	s.parentChange(w, r, p, func() (chatChange, error) { return editFn(who{parentID: p.ID}, r) })
}

func (s *Server) handleParentDelete(w http.ResponseWriter, r *http.Request, p model.Parent) {
	s.parentChange(w, r, p, func() (chatChange, error) { return deleteFn(who{parentID: p.ID}), nil })
}

func (s *Server) handleParentReact(w http.ResponseWriter, r *http.Request, p model.Parent) {
	s.parentChange(w, r, p, func() (chatChange, error) { return reactFn(who{parentID: p.ID}, r) })
}

func (s *Server) parentChange(w http.ResponseWriter, r *http.Request, p model.Parent, make func() (chatChange, error)) {
	thread, event, devices, err := s.parentThread(r, p)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	fn, err := make()
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.changeMessage(w, thread, p.FamilyID, event, devices, r.PathValue("mid"), fn)
}

// POST /api/v1/children/{id}/files?name=…
func (s *Server) handleParentFile(w http.ResponseWriter, r *http.Request, p model.Parent) {
	if _, _, _, err := s.parentThread(r, p); err != nil {
		writeStoreErr(w, err)
		return
	}
	att, err := s.saveFile(r)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.parentSend(w, r, p, truncate(strings.TrimSpace(r.URL.Query().Get("text")), messageMaxLen), att)
}

func (s *Server) handleParentGetFile(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var m model.Message
	err := s.st.View(func(st *model.State) error {
		thread, _, err := s.threadOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		x := fileOf(st, thread, r.PathValue("file"))
		if x == nil {
			return errNotFound
		}
		m = *x
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.serveFile(w, r, m)
}

// POST /api/v1/children/{id}/typing
func (s *Server) handleParentTyping(w http.ResponseWriter, r *http.Request, p model.Parent) {
	_, event, devices, err := s.parentThread(r, p)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	for _, d := range devices {
		s.hub.PublishDevice(d, Event{Type: "typing", Name: p.Name})
	}
	s.hub.PublishFamily(p.FamilyID, Event{Type: "typing", ChildID: event, Name: p.Name, By: p.ID})
	w.WriteHeader(http.StatusNoContent)
}

// ---- device side ----

func (s *Server) deviceThread(d model.Device) (familyID string, others []string, err error) {
	err = s.st.View(func(st *model.State) error {
		c := st.Children[d.ChildID]
		if c == nil {
			return errNotFound
		}
		familyID = c.FamilyID
		for _, id := range s.childDevices(st, c.ID) {
			if id != d.ID {
				others = append(others, id)
			}
		}
		return nil
	})
	return
}

func (s *Server) deviceChange(w http.ResponseWriter, r *http.Request, d model.Device, make func() (chatChange, error)) {
	familyID, others, err := s.deviceThread(d)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	fn, err := make()
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.changeMessage(w, d.ChildID, familyID, d.ChildID, others, r.PathValue("mid"), fn)
}

func (s *Server) handleDeviceEdit(w http.ResponseWriter, r *http.Request, d model.Device) {
	s.deviceChange(w, r, d, func() (chatChange, error) { return editFn(who{child: true}, r) })
}

func (s *Server) handleDeviceDelete(w http.ResponseWriter, r *http.Request, d model.Device) {
	s.deviceChange(w, r, d, func() (chatChange, error) { return deleteFn(who{child: true}), nil })
}

func (s *Server) handleDeviceReact(w http.ResponseWriter, r *http.Request, d model.Device) {
	s.deviceChange(w, r, d, func() (chatChange, error) { return reactFn(who{child: true}, r) })
}

func (s *Server) handleDeviceFile(w http.ResponseWriter, r *http.Request, d model.Device) {
	att, err := s.saveFile(r)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.deviceSend(w, r, d, truncate(strings.TrimSpace(r.URL.Query().Get("text")), messageMaxLen), att)
}

func (s *Server) handleDeviceGetFile(w http.ResponseWriter, r *http.Request, d model.Device) {
	var m model.Message
	ok := false
	s.st.View(func(st *model.State) error {
		if x := fileOf(st, d.ChildID, r.PathValue("file")); x != nil {
			m, ok = *x, true
		}
		return nil
	})
	if !ok {
		writeErr(w, http.StatusNotFound, "file not found")
		return
	}
	s.serveFile(w, r, m)
}

func (s *Server) handleDeviceTyping(w http.ResponseWriter, r *http.Request, d model.Device) {
	familyID, _, err := s.deviceThread(d)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	var name string
	s.st.View(func(st *model.State) error {
		if c := st.Children[d.ChildID]; c != nil {
			name = c.Name
		}
		return nil
	})
	s.hub.PublishFamily(familyID, Event{Type: "typing", ChildID: d.ChildID, Name: name})
	w.WriteHeader(http.StatusNoContent)
}
