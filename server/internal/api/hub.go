package api

import (
	"encoding/json"
	"fmt"
	"net/http"
	"sync"
	"time"
)

// Event is pushed over Server-Sent Events. Events are only hints ("something
// changed, refetch"); clients always fetch the authoritative state over the
// normal API, so a lost event never loses data.
type Event struct {
	Type    string `json:"type"` // policy | request | alert | status | message | typing | call | call_signal
	Version int64  `json:"version,omitempty"`
	ChildID string `json:"child_id,omitempty"`

	// Voice calls (see calls.go). Unlike the other events these carry the
	// data itself: call setup can't wait for a refetch.
	CallID string          `json:"call_id,omitempty"`
	Kind   string          `json:"kind,omitempty"` // call_signal: accept | decline | offer | answer | ice | hangup | missed | taken
	Data   json.RawMessage `json:"data,omitempty"`
	Name   string          `json:"name,omitempty"` // call: who is calling
	Ice    json.RawMessage `json:"ice,omitempty"`  // call: ICE servers for the callee
	// ForParent limits a family event to one parent (a child calling them).
	ForParent string `json:"for_parent,omitempty"`
	// By: the parent who caused it (typing), so their own app can ignore it.
	By string `json:"by,omitempty"`
}

type Hub struct {
	mu      sync.Mutex
	devices map[string]map[chan Event]struct{}
	family  map[string]map[chan Event]struct{}
}

func NewHub() *Hub {
	return &Hub{devices: map[string]map[chan Event]struct{}{}, family: map[string]map[chan Event]struct{}{}}
}

func (h *Hub) sub(m map[string]map[chan Event]struct{}, key string) chan Event {
	// Roomy: a call's ICE candidates arrive in quick bursts.
	ch := make(chan Event, 64)
	h.mu.Lock()
	if m[key] == nil {
		m[key] = map[chan Event]struct{}{}
	}
	m[key][ch] = struct{}{}
	h.mu.Unlock()
	return ch
}

func (h *Hub) unsub(m map[string]map[chan Event]struct{}, key string, ch chan Event) {
	h.mu.Lock()
	delete(m[key], ch)
	if len(m[key]) == 0 {
		delete(m, key)
	}
	h.mu.Unlock()
}

func (h *Hub) pub(m map[string]map[chan Event]struct{}, key string, e Event) {
	h.mu.Lock()
	defer h.mu.Unlock()
	for ch := range m[key] {
		select {
		case ch <- e:
		default: // slow client: drop; it refetches on reconnect anyway
		}
	}
}

func (h *Hub) PublishDevice(deviceID string, e Event) { h.pub(h.devices, deviceID, e) }
func (h *Hub) PublishFamily(familyID string, e Event) { h.pub(h.family, familyID, e) }

func (h *Hub) DeviceOnline(deviceID string) bool {
	h.mu.Lock()
	defer h.mu.Unlock()
	return len(h.devices[deviceID]) > 0
}

// stream writes events until the client disconnects. A comment line every
// 25 s keeps NAT tables (including MikroTik's) and mobile carriers from
// dropping the idle connection.
func stream(w http.ResponseWriter, r *http.Request, ch chan Event, hello Event) {
	fl, ok := w.(http.Flusher)
	if !ok {
		http.Error(w, "streaming unsupported", http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("X-Accel-Buffering", "no")
	send := func(e Event) bool {
		b, _ := json.Marshal(e)
		if _, err := fmt.Fprintf(w, "event: %s\ndata: %s\n\n", e.Type, b); err != nil {
			return false
		}
		fl.Flush()
		return true
	}
	if !send(hello) {
		return
	}
	ka := time.NewTicker(25 * time.Second)
	defer ka.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case e := <-ch:
			if !send(e) {
				return
			}
		case <-ka.C:
			if _, err := fmt.Fprint(w, ": ka\n\n"); err != nil {
				return
			}
			fl.Flush()
		}
	}
}
