package api

import (
	"crypto/hmac"
	"crypto/sha1"
	"encoding/base64"
	"strings"
	"testing"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

func familyOf(e *env) string {
	var fam string
	e.srv.st.View(func(st *model.State) error {
		for _, p := range st.Parents {
			fam = p.FamilyID
		}
		return nil
	})
	return fam
}

func nextEvent(t *testing.T, ch chan Event, typ string) Event {
	t.Helper()
	deadline := time.After(3 * time.Second)
	for {
		select {
		case e := <-ch:
			if e.Type == typ {
				return e
			}
		case <-deadline:
			t.Fatalf("no %q event", typ)
		}
	}
}

func noEvent(t *testing.T, ch chan Event, typ string) {
	t.Helper()
	deadline := time.After(200 * time.Millisecond)
	for {
		select {
		case e := <-ch:
			if e.Type == typ {
				t.Fatalf("unexpected %q event: %+v", typ, e)
			}
		case <-deadline:
			return
		}
	}
}

func TestTurnCredentials(t *testing.T) {
	e := newEnv(t)
	e.srv.cfg.TurnURLs = []string{"stun:h:3478", "turn:h:3478?transport=udp", "turn:h:3478?transport=tcp"}
	e.srv.cfg.TurnSecret = "s3cret"
	ice := e.srv.iceServers("p-x")
	if len(ice) != 2 || len(ice[0].URLs) != 1 || len(ice[1].URLs) != 2 {
		t.Fatalf("ice %+v", ice)
	}
	mac := hmac.New(sha1.New, []byte("s3cret"))
	mac.Write([]byte(ice[1].Username))
	if ice[1].Credential != base64.StdEncoding.EncodeToString(mac.Sum(nil)) || !strings.HasSuffix(ice[1].Username, ":p-x") {
		t.Fatalf("credential %+v", ice[1])
	}
	// No relay configured: an empty list, not null.
	e.srv.cfg.TurnURLs = nil
	if got := e.srv.iceServers("x"); got == nil || len(got) != 0 {
		t.Fatalf("empty ice %v", got)
	}
}

// A parent calls the child; the phone answers; offer/answer/ICE pass through; hang up.
func TestParentCallsChild(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, did := e.setupFamily()
	fam := familyOf(e)

	e.do("POST", "/api/v1/children/"+cid+"/calls", ptok, nil, 409, nil) // phone not connected
	dev := e.srv.hub.sub(e.srv.hub.devices, did)
	parent := e.srv.hub.sub(e.srv.hub.family, fam)

	var started struct {
		CallID string `json:"call_id"`
	}
	e.do("POST", "/api/v1/children/"+cid+"/calls", ptok, nil, 201, &started)
	ring := nextEvent(t, dev, "call")
	if ring.CallID != started.CallID || ring.Name != "بابا" {
		t.Fatalf("ring %+v", ring)
	}
	e.do("POST", "/api/v1/children/"+cid+"/calls", ptok, nil, 409, nil) // busy

	sig := "/api/v1/device/calls/" + started.CallID + "/signal"
	e.do("POST", sig, dtok, map[string]any{"kind": "nonsense"}, 400, nil)
	e.do("POST", sig, dtok, map[string]any{"kind": "accept"}, 204, nil)
	if ev := nextEvent(t, parent, "call_signal"); ev.Kind != "accept" || ev.CallID != started.CallID {
		t.Fatalf("accept %+v", ev)
	}
	e.do("POST", "/api/v1/calls/"+started.CallID+"/signal", ptok, map[string]any{"kind": "offer", "data": map[string]any{"sdp": "v=0"}}, 204, nil)
	if ev := nextEvent(t, dev, "call_signal"); ev.Kind != "offer" || !strings.Contains(string(ev.Data), "v=0") {
		t.Fatalf("offer %+v", ev)
	}
	e.do("POST", sig, dtok, map[string]any{"kind": "hangup"}, 204, nil)
	if ev := nextEvent(t, parent, "call_signal"); ev.Kind != "hangup" {
		t.Fatalf("hangup %+v", ev)
	}
	e.do("POST", sig, dtok, map[string]any{"kind": "ice"}, 410, nil) // ended
}

// The child calls one parent; only that parent's stream gets it; no answer → missed + chat line.
func TestChildCallsParentMissed(t *testing.T) {
	old := ringTimeout
	ringTimeout = 150 * time.Millisecond
	defer func() { ringTimeout = old }()

	e := newEnv(t)
	ptok, cid, dtok, did := e.setupFamily()
	var pol Policy
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &pol)
	if len(pol.Parents) != 1 || pol.Parents[0].Name != "بابا" {
		t.Fatalf("policy parents %+v", pol.Parents)
	}
	pid := pol.Parents[0].ID
	fam := familyOf(e)
	parent := e.srv.hub.sub(e.srv.hub.family, fam)
	dev := e.srv.hub.sub(e.srv.hub.devices, did)

	e.do("POST", "/api/v1/device/calls", dtok, map[string]any{"parent_id": "nope"}, 404, nil)
	var started struct {
		CallID string `json:"call_id"`
	}
	e.do("POST", "/api/v1/device/calls", dtok, map[string]any{"parent_id": pid}, 201, &started)
	ring := nextEvent(t, parent, "call")
	if ring.ForParent != pid || ring.ChildID != cid {
		t.Fatalf("ring %+v", ring)
	}
	if ev := nextEvent(t, parent, "call_signal"); ev.Kind != "missed" {
		t.Fatalf("missed %+v", ev)
	}
	if ev := nextEvent(t, dev, "call_signal"); ev.Kind != "missed" {
		t.Fatalf("device missed %+v", ev)
	}
	var msgs []struct {
		From string `json:"from"`
		Text string `json:"text"`
	}
	e.do("GET", "/api/v1/children/"+cid+"/messages", ptok, nil, 200, &msgs)
	if len(msgs) == 0 || msgs[len(msgs)-1].Text != "📞 تماس بی‌پاسخ" || msgs[len(msgs)-1].From != "child" {
		t.Fatalf("messages %+v", msgs)
	}
	noEvent(t, parent, "call")
}

// One parent calls the other; only the callee's stream rings; answer and hang up.
func TestParentCallsParent(t *testing.T) {
	e := newEnv(t)
	ptok, _, _, _ := e.setupFamily()
	var inv struct{ Code string }
	e.do("POST", "/api/v1/family/invite", ptok, map[string]any{}, 200, &inv)
	var reg struct {
		Token    string
		ParentID string `json:"parent_id"`
	}
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": inv.Code, "name": "مامان"}, 200, &reg)
	mom := reg.Token
	var momID, dadID string
	e.srv.st.View(func(st *model.State) error {
		for _, p := range st.Parents {
			if p.Name == "مامان" {
				momID = p.ID
			} else {
				dadID = p.ID
			}
		}
		return nil
	})
	fam := familyOf(e)
	stream := e.srv.hub.sub(e.srv.hub.family, fam)

	e.do("POST", "/api/v1/parents/"+dadID+"/calls", ptok, nil, 404, nil) // not yourself
	var started struct {
		CallID string `json:"call_id"`
	}
	e.do("POST", "/api/v1/parents/"+momID+"/calls", ptok, nil, 201, &started)
	ring := nextEvent(t, stream, "call")
	if ring.ForParent != momID || ring.Name != "بابا" {
		t.Fatalf("ring %+v", ring)
	}
	e.do("POST", "/api/v1/calls/"+started.CallID+"/signal", mom, map[string]any{"kind": "accept"}, 204, nil)
	if ev := nextEvent(t, stream, "call_signal"); ev.Kind != "accept" || ev.ForParent != dadID {
		t.Fatalf("accept %+v", ev)
	}
	e.do("POST", "/api/v1/calls/"+started.CallID+"/signal", ptok, map[string]any{"kind": "hangup"}, 204, nil)
	if ev := nextEvent(t, stream, "call_signal"); ev.Kind != "hangup" || ev.ForParent != momID {
		t.Fatalf("hangup %+v", ev)
	}
	e.do("POST", "/api/v1/calls/"+started.CallID+"/signal", mom, map[string]any{"kind": "ice"}, 410, nil)
}
