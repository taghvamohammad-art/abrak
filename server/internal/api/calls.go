package api

import (
	"crypto/hmac"
	"crypto/sha1"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

/*
Voice calls between a parent (کودک‌بان) and a child's phone (ابرک).

The audio itself is WebRTC: the two apps connect directly when they can,
otherwise through a TURN relay (coturn next to this server). This server
only does the "signalling": it rings the other side and passes the WebRTC
offer/answer/ICE messages between the two over the event streams.

Calls live in memory only; a restart drops a ringing call, which the apps
treat like a hang-up.
*/

var ringTimeout = 45 * time.Second // var: tests shorten it

// ICEServer is one STUN/TURN entry as WebRTC expects it.
type ICEServer struct {
	URLs       []string `json:"urls"`
	Username   string   `json:"username,omitempty"`
	Credential string   `json:"credential,omitempty"`
}

// iceServers: the configured TURN/STUN URLs with short-lived credentials
// (coturn's "use-auth-secret": username "expiry:who", password
// base64(HMAC-SHA1(secret, username))).
func (s *Server) iceServers(who string) []ICEServer {
	if len(s.cfg.TurnURLs) == 0 {
		return []ICEServer{}
	}
	var stun, turn []string
	for _, u := range s.cfg.TurnURLs {
		if strings.HasPrefix(u, "stun:") {
			stun = append(stun, u)
		} else {
			turn = append(turn, u)
		}
	}
	var out []ICEServer
	if len(stun) > 0 {
		out = append(out, ICEServer{URLs: stun})
	}
	if len(turn) > 0 && s.cfg.TurnSecret != "" {
		user := fmt.Sprintf("%d:%s", s.cfg.Now().Add(12*time.Hour).Unix(), who)
		mac := hmac.New(sha1.New, []byte(s.cfg.TurnSecret))
		mac.Write([]byte(user))
		out = append(out, ICEServer{URLs: turn, Username: user, Credential: base64.StdEncoding.EncodeToString(mac.Sum(nil))})
	}
	return out
}

type call struct {
	ID        string
	FamilyID  string
	ChildID   string
	ParentID  string // the parent in the call (for a call between parents: the caller)
	Callee    string // a call between two parents: the parent being called (ChildID is then "")
	DeviceID  string // the child's phone in the call ("" while a parent's call rings on every phone)
	FromChild bool
	Active    bool // answered
	Created   time.Time
	timer     *time.Timer
}

type calls struct {
	mu sync.Mutex
	m  map[string]*call
}

func (cs *calls) get(id string) *call {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	return cs.m[id]
}

// busy: the child or the parent is already in (or ringing for) a call.
func (cs *calls) busy(childID, parentID string) bool {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	for _, c := range cs.m {
		if (childID != "" && c.ChildID == childID) || c.ParentID == parentID || c.Callee == parentID {
			return true
		}
	}
	return false
}

func (cs *calls) add(c *call) {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	if cs.m == nil {
		cs.m = map[string]*call{}
	}
	cs.m[c.ID] = c
}

// device: the child's phone in the call, "" while still ringing on all.
func (cs *calls) device(c *call) string {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	return c.DeviceID
}

// removeIfRinging ends a call that nobody answered; false if it was answered or is gone.
func (cs *calls) removeIfRinging(id string) bool {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	c := cs.m[id]
	if c == nil || c.Active {
		return false
	}
	delete(cs.m, id)
	return true
}

func (cs *calls) remove(id string) *call {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	c := cs.m[id]
	if c != nil {
		if c.timer != nil {
			c.timer.Stop()
		}
		delete(cs.m, id)
	}
	return c
}

// toParent / toDevices send a call event to the parent side / the phone side.
func (s *Server) toParent(c *call, e Event) { s.toParentID(c, c.ParentID, e) }

func (s *Server) toParentID(c *call, parentID string, e Event) {
	e.CallID, e.ChildID, e.ForParent = c.ID, c.ChildID, parentID
	s.hub.PublishFamily(c.FamilyID, e)
}

func (s *Server) toDevices(c *call, devices []string, e Event) {
	e.CallID, e.ChildID = c.ID, c.ChildID
	for _, id := range devices {
		s.hub.PublishDevice(id, e)
	}
}

func (s *Server) devicesOf(childID string) []string {
	var out []string
	s.st.View(func(st *model.State) error {
		out = s.childDevices(st, childID)
		return nil
	})
	return out
}

func iceJSON(v []ICEServer) json.RawMessage {
	b, _ := json.Marshal(v)
	return b
}

// ring starts the "no answer" timer: after ringTimeout both sides hear
// "missed" and the chat gets a "missed call" line.
func (s *Server) ring(c *call) {
	t := time.AfterFunc(ringTimeout, func() {
		if !s.calls.removeIfRinging(c.ID) {
			return
		}
		s.toParent(c, Event{Type: "call_signal", Kind: "missed"})
		if c.Callee != "" {
			s.toParentID(c, c.Callee, Event{Type: "call_signal", Kind: "missed"})
			return
		}
		s.toDevices(c, s.devicesOf(c.ChildID), Event{Type: "call_signal", Kind: "missed"})
		s.noteMissed(c)
	})
	s.calls.mu.Lock()
	c.timer = t
	s.calls.mu.Unlock()
}

// noteMissed leaves "📞 تماس بی‌پاسخ" in the chat, from the side that called.
func (s *Server) noteMissed(c *call) {
	from := "parent"
	var familyID string
	s.st.Update(func(st *model.State) error {
		ch := st.Children[c.ChildID]
		if ch == nil {
			return errNotFound
		}
		familyID = ch.FamilyID
		author := ch.Name
		if c.FromChild {
			from = "child"
		} else if p := st.Parents[c.ParentID]; p != nil {
			author = p.Name
		}
		s.addMessage(st, ch.ID, from, author, "📞 تماس بی‌پاسخ", attachment{})
		return nil
	})
	if familyID != "" {
		s.hub.PublishFamily(familyID, Event{Type: "message", ChildID: c.ChildID})
		for _, id := range s.devicesOf(c.ChildID) {
			s.hub.PublishDevice(id, Event{Type: "message"})
		}
	}
}

// GET /api/v1/calls/ice and /api/v1/device/calls/ice
func (s *Server) handleParentICE(w http.ResponseWriter, r *http.Request, p model.Parent) {
	writeJSON(w, http.StatusOK, map[string]any{"ice_servers": s.iceServers("p-" + p.ID)})
}

func (s *Server) handleDeviceICE(w http.ResponseWriter, r *http.Request, d model.Device) {
	writeJSON(w, http.StatusOK, map[string]any{"ice_servers": s.iceServers("d-" + d.ID)})
}

// POST /api/v1/children/{id}/calls — a parent calls the child: every phone of
// the child rings; the first to answer takes it.
func (s *Server) handleParentCall(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var c *call
	var devices []string
	err := s.st.View(func(st *model.State) error {
		ch, err := s.childOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		if ch.Kind == model.KindTV {
			return invalid("a TV can't take calls")
		}
		devices = s.childDevices(st, ch.ID)
		c = &call{ID: newID("cal"), FamilyID: ch.FamilyID, ChildID: ch.ID, ParentID: p.ID, Created: s.cfg.Now()}
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	online := false
	for _, id := range devices {
		online = online || s.hub.DeviceOnline(id)
	}
	if !online {
		writeErr(w, http.StatusConflict, "the child's phone is not connected")
		return
	}
	if s.calls.busy(c.ChildID, c.ParentID) {
		writeErr(w, http.StatusConflict, "busy")
		return
	}
	s.calls.add(c)
	s.ring(c)
	s.toDevices(c, devices, Event{Type: "call", Name: p.Name, Ice: iceJSON(s.iceServers("d-" + c.ChildID))})
	writeJSON(w, http.StatusCreated, map[string]any{"call_id": c.ID, "ice_servers": s.iceServers("p-" + p.ID)})
}

// POST /api/v1/parents/{id}/calls — a parent calls the other parent.
func (s *Server) handleParentToParent(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var c *call
	err := s.st.View(func(st *model.State) error {
		q := st.Parents[r.PathValue("id")]
		if q == nil || q.FamilyID != p.FamilyID || q.ID == p.ID {
			return errNotFound
		}
		c = &call{ID: newID("cal"), FamilyID: p.FamilyID, ParentID: p.ID, Callee: q.ID, Created: s.cfg.Now()}
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	if s.calls.busy("", c.ParentID) || s.calls.busy("", c.Callee) {
		writeErr(w, http.StatusConflict, "busy")
		return
	}
	s.calls.add(c)
	s.ring(c)
	s.toParentID(c, c.Callee, Event{Type: "call", Name: p.Name, Ice: iceJSON(s.iceServers("p-" + c.Callee))})
	writeJSON(w, http.StatusCreated, map[string]any{"call_id": c.ID, "ice_servers": s.iceServers("p-" + p.ID)})
}

// POST /api/v1/device/calls {parent_id} — the child calls one parent.
func (s *Server) handleDeviceCall(w http.ResponseWriter, r *http.Request, d model.Device) {
	var in struct {
		ParentID string `json:"parent_id"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	var c *call
	var name string
	err := s.st.View(func(st *model.State) error {
		ch := st.Children[d.ChildID]
		p := st.Parents[in.ParentID]
		if ch == nil || p == nil || p.FamilyID != ch.FamilyID {
			return errNotFound
		}
		name = ch.Name
		c = &call{
			ID: newID("cal"), FamilyID: ch.FamilyID, ChildID: ch.ID, ParentID: p.ID, DeviceID: d.ID,
			FromChild: true, Created: s.cfg.Now(),
		}
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	if s.calls.busy(c.ChildID, c.ParentID) {
		writeErr(w, http.StatusConflict, "busy")
		return
	}
	s.calls.add(c)
	s.ring(c)
	s.toParent(c, Event{Type: "call", Name: name, Ice: iceJSON(s.iceServers("p-" + c.ParentID))})
	writeJSON(w, http.StatusCreated, map[string]any{"call_id": c.ID, "ice_servers": s.iceServers("d-" + d.ID)})
}

var signalKinds = map[string]bool{"accept": true, "decline": true, "offer": true, "answer": true, "ice": true, "hangup": true}

type signalIn struct {
	Kind string          `json:"kind"`
	Data json.RawMessage `json:"data"`
}

func readSignal(r *http.Request) (signalIn, error) {
	var in signalIn
	if err := readJSON(r, &in); err != nil {
		return in, err
	}
	if !signalKinds[in.Kind] {
		return in, invalid("bad kind")
	}
	if len(in.Data) > 16<<10 {
		return in, invalid("data too large")
	}
	return in, nil
}

// POST /api/v1/calls/{id}/signal — from the parent in the call.
func (s *Server) handleParentSignal(w http.ResponseWriter, r *http.Request, p model.Parent) {
	in, err := readSignal(r)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	c := s.calls.get(r.PathValue("id"))
	if c == nil || (c.ParentID != p.ID && c.Callee != p.ID) {
		writeErr(w, http.StatusGone, "call ended")
		return
	}
	if c.Callee != "" {
		// Between two parents: pass it to the other one.
		other := c.Callee
		if p.ID == c.Callee {
			other = c.ParentID
		}
		switch in.Kind {
		case "accept":
			s.calls.mu.Lock()
			c.Active = true
			if c.timer != nil {
				c.timer.Stop()
			}
			s.calls.mu.Unlock()
		case "decline", "hangup":
			s.calls.remove(c.ID)
		}
		s.toParentID(c, other, Event{Type: "call_signal", Kind: in.Kind, Data: in.Data})
		w.WriteHeader(http.StatusNoContent)
		return
	}
	s.signal(c, false, "", in)
	w.WriteHeader(http.StatusNoContent)
}

// POST /api/v1/device/calls/{id}/signal — from the child's phone.
func (s *Server) handleDeviceSignal(w http.ResponseWriter, r *http.Request, d model.Device) {
	in, err := readSignal(r)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	c := s.calls.get(r.PathValue("id"))
	if c == nil || c.ChildID != d.ChildID || (s.calls.device(c) != "" && s.calls.device(c) != d.ID) {
		writeErr(w, http.StatusGone, "call ended")
		return
	}
	s.signal(c, true, d.ID, in)
	w.WriteHeader(http.StatusNoContent)
}

// signal passes one message to the other side and keeps the call's state.
func (s *Server) signal(c *call, fromDevice bool, deviceID string, in signalIn) {
	e := Event{Type: "call_signal", Kind: in.Kind, Data: in.Data}
	switch in.Kind {
	case "accept":
		s.calls.mu.Lock()
		c.Active = true
		if c.timer != nil {
			c.timer.Stop()
		}
		var others []string
		if fromDevice && c.DeviceID == "" {
			c.DeviceID = deviceID
			// The child's other phones stop ringing.
			for _, id := range s.devicesOf(c.ChildID) {
				if id != deviceID {
					others = append(others, id)
				}
			}
		}
		s.calls.mu.Unlock()
		s.toDevices(c, others, Event{Type: "call_signal", Kind: "taken"})
	case "decline", "hangup":
		s.calls.remove(c.ID)
		if fromDevice && s.calls.device(c) == "" {
			// Turned down on one phone while it rang on all: stop the others.
			var others []string
			for _, id := range s.devicesOf(c.ChildID) {
				if id != deviceID {
					others = append(others, id)
				}
			}
			s.toDevices(c, others, Event{Type: "call_signal", Kind: "taken"})
		}
	}
	if fromDevice {
		s.toParent(c, e)
		return
	}
	if dev := s.calls.device(c); dev != "" {
		s.toDevices(c, []string{dev}, e)
	} else {
		// Still ringing on every phone (e.g. the parent hangs up first).
		s.toDevices(c, s.devicesOf(c.ChildID), e)
	}
}
