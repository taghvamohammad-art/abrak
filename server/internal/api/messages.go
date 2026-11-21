package api

import (
	"net/http"
	"sort"
	"strings"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

// Chat between a child and the family's parents. Short texts only; the
// newest messagesKept per child are stored. Each side marks what it has seen
// read, so both apps can show unread counts and "seen" ticks.

const (
	messagesKept  = 200
	messageMaxLen = 500
	messagesShown = 100
)

// The parents' own chat: the path id "parents" in place of a child id, on
// the same endpoints (messages, read, photos, voices). Stored like a child's
// chat under the thread id "parents-<family id>"; children never see it.
const parentsThread = "parents"

// threadOf resolves a path id to a chat thread: a child of this parent's
// family, or the family's parents' chat.
func (s *Server) threadOf(st *model.State, p model.Parent, id string) (thread string, parents bool, err error) {
	if id == parentsThread {
		return "parents-" + p.FamilyID, true, nil
	}
	c, err := s.childOf(st, p, id)
	if err != nil {
		return "", false, err
	}
	return c.ID, false, nil
}

// markReadByParent marks the other parents' messages in the parents' chat read.
func markReadByParent(st *model.State, thread, me string) bool {
	changed := false
	for _, m := range st.Messages {
		if m.ChildID == thread && m.ParentID != me && !m.Read {
			m.Read = true
			changed = true
		}
	}
	return changed
}

// parentsUnread counts the other parents' unread messages to me.
func parentsUnread(st *model.State, p model.Parent) int {
	thread := "parents-" + p.FamilyID
	n := 0
	for _, m := range st.Messages {
		if m.ChildID == thread && m.ParentID != p.ID && !m.Read {
			n++
		}
	}
	return n
}

func listMessages(st *model.State, childID string) []model.Message {
	out := []model.Message{}
	for _, m := range st.Messages {
		if m.ChildID == childID {
			out = append(out, *m)
		}
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Created.Before(out[j].Created) })
	if len(out) > messagesShown {
		out = out[len(out)-messagesShown:]
	}
	return out
}

// attachment of a message: a photo or a voice message (or nothing).
type attachment struct {
	Photo   string
	Voice   string
	VoiceMs int
}

// file is the stored file of the attachment, if any.
func (a attachment) file() string {
	if a.Voice != "" {
		return a.Voice
	}
	return a.Photo
}

func (s *Server) addMessage(st *model.State, childID, from, author, text string, att attachment) model.Message {
	var mine []*model.Message
	now := s.cfg.Now()
	for _, x := range st.Messages {
		if x.ChildID == childID {
			mine = append(mine, x)
			// Keep the conversation strictly ordered even if two messages
			// land in the same instant (or the clock steps back).
			if !now.After(x.Created) {
				now = x.Created.Add(time.Millisecond)
			}
		}
	}
	m := model.Message{
		ID: newID("msg"), ChildID: childID, From: from, Author: author,
		Text: text, Photo: att.Photo, Voice: att.Voice, VoiceMs: att.VoiceMs, Created: now,
	}
	st.Messages[m.ID] = &m
	mine = append(mine, &m)
	if len(mine) > messagesKept {
		sort.Slice(mine, func(i, j int) bool { return mine[i].Created.Before(mine[j].Created) })
		for _, x := range mine[:len(mine)-messagesKept] {
			s.removePhoto(x.Photo)
			s.removePhoto(x.Voice)
			delete(st.Messages, x.ID)
		}
	}
	return m
}

func readText(r *http.Request) (string, error) {
	var in struct {
		Text string `json:"text"`
	}
	if err := readJSON(r, &in); err != nil {
		return "", err
	}
	t := strings.TrimSpace(in.Text)
	if t == "" {
		return "", invalid("text required")
	}
	return truncate(t, messageMaxLen), nil
}

// markRead marks the other side's messages to this child as read; reports whether anything changed.
func markRead(st *model.State, childID, from string) bool {
	changed := false
	for _, m := range st.Messages {
		if m.ChildID == childID && m.From == from && !m.Read {
			m.Read = true
			changed = true
		}
	}
	return changed
}

func (s *Server) childDevices(st *model.State, childID string) []string {
	var ids []string
	for _, d := range st.Devices {
		if d.ChildID == childID {
			ids = append(ids, d.ID)
		}
	}
	return ids
}

// ---- parent side ----

// GET /api/v1/children/{id}/messages — oldest first, newest 100.
func (s *Server) handleParentMessages(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var out []model.Message
	err := s.st.View(func(st *model.State) error {
		thread, _, err := s.threadOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		out = listMessages(st, thread)
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, out)
}

// POST /api/v1/children/{id}/messages {text}
func (s *Server) handleParentSend(w http.ResponseWriter, r *http.Request, p model.Parent) {
	text, err := readText(r)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.parentSend(w, r, p, text, attachment{})
}

func (s *Server) parentSend(w http.ResponseWriter, r *http.Request, p model.Parent, text string, att attachment) {
	var m model.Message
	var err error
	var devices []string
	var event string
	err = s.st.Update(func(st *model.State) error {
		thread, parents, err := s.threadOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		// Answering means the parent has seen what the other side wrote.
		if parents {
			markReadByParent(st, thread, p.ID)
			event = parentsThread
		} else {
			markRead(st, thread, "child")
			devices = s.childDevices(st, thread)
			event = thread
		}
		m = s.addMessage(st, thread, "parent", p.Name, text, att)
		m.ParentID = p.ID
		st.Messages[m.ID].ParentID = p.ID
		return nil
	})
	if err != nil {
		s.removePhoto(att.file()) // not sent: don't keep the file
		writeStoreErr(w, err)
		return
	}
	for _, d := range devices {
		s.hub.PublishDevice(d, Event{Type: "message"})
	}
	s.hub.PublishFamily(p.FamilyID, Event{Type: "message", ChildID: event})
	writeJSON(w, http.StatusCreated, m)
}

// POST /api/v1/children/{id}/messages/read — the parent opened the chat.
func (s *Server) handleParentRead(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var changed bool
	var devices []string
	var childID string
	err := s.st.Update(func(st *model.State) error {
		thread, parents, err := s.threadOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		if parents {
			childID = parentsThread
			changed = markReadByParent(st, thread, p.ID)
			return nil
		}
		childID = thread
		changed = markRead(st, thread, "child")
		devices = s.childDevices(st, thread)
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	if changed {
		for _, d := range devices {
			s.hub.PublishDevice(d, Event{Type: "message"}) // "seen" ticks
		}
		s.hub.PublishFamily(p.FamilyID, Event{Type: "message", ChildID: childID})
	}
	w.WriteHeader(http.StatusNoContent)
}

// ---- device side ----

// GET /api/v1/device/messages
func (s *Server) handleDeviceMessages(w http.ResponseWriter, r *http.Request, d model.Device) {
	var out []model.Message
	s.st.View(func(st *model.State) error {
		out = listMessages(st, d.ChildID)
		return nil
	})
	writeJSON(w, http.StatusOK, out)
}

// POST /api/v1/device/messages {text}
func (s *Server) handleDeviceSend(w http.ResponseWriter, r *http.Request, d model.Device) {
	text, err := readText(r)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.deviceSend(w, d, text, attachment{})
}

func (s *Server) deviceSend(w http.ResponseWriter, d model.Device, text string, att attachment) {
	var m model.Message
	var err error
	var familyID string
	var others []string
	err = s.st.Update(func(st *model.State) error {
		c := st.Children[d.ChildID]
		if c == nil {
			return errNotFound
		}
		// Flood guard: at most 30 unanswered messages in a row.
		unread := 0
		for _, x := range st.Messages {
			if x.ChildID == c.ID && x.From == "child" && !x.Read {
				unread++
			}
		}
		if unread >= 30 {
			return invalid("too many unread messages")
		}
		familyID = c.FamilyID
		markRead(st, c.ID, "parent")
		m = s.addMessage(st, c.ID, "child", c.Name, text, att)
		for _, id := range s.childDevices(st, c.ID) {
			if id != d.ID {
				others = append(others, id)
			}
		}
		return nil
	})
	if err != nil {
		s.removePhoto(att.file()) // not sent: don't keep the file
		writeStoreErr(w, err)
		return
	}
	s.hub.PublishFamily(familyID, Event{Type: "message", ChildID: d.ChildID})
	for _, id := range others {
		s.hub.PublishDevice(id, Event{Type: "message"})
	}
	writeJSON(w, http.StatusCreated, m)
}

// POST /api/v1/device/messages/read — the child opened the chat.
func (s *Server) handleDeviceRead(w http.ResponseWriter, r *http.Request, d model.Device) {
	var changed bool
	var familyID string
	s.st.Update(func(st *model.State) error {
		if c := st.Children[d.ChildID]; c != nil {
			familyID = c.FamilyID
			changed = markRead(st, c.ID, "parent")
		}
		return nil
	})
	if changed {
		s.hub.PublishFamily(familyID, Event{Type: "message", ChildID: d.ChildID})
	}
	w.WriteHeader(http.StatusNoContent)
}
