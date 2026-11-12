package api

import (
	"testing"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

func TestChatBothWays(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()

	var m model.Message
	e.do("POST", "/api/v1/device/messages", dtok, map[string]any{"text": "  بیا دنبالم  "}, 201, &m)
	if m.From != "child" || m.Author != "آرین" || m.Text != "بیا دنبالم" {
		t.Fatalf("child message %+v", m)
	}
	e.do("POST", "/api/v1/device/messages", dtok, map[string]any{"text": "   "}, 400, nil)

	var fam struct {
		Children []ChildSummary `json:"children"`
	}
	e.do("GET", "/api/v1/family", ptok, nil, 200, &fam)
	if fam.Children[0].UnreadMessages != 1 {
		t.Fatalf("unread for parent = %d", fam.Children[0].UnreadMessages)
	}

	e.do("POST", "/api/v1/children/"+cid+"/messages", ptok, map[string]any{"text": "ده دقیقه دیگه می‌رسم"}, 201, &m)
	if m.From != "parent" || m.Author != "بابا" {
		t.Fatalf("parent message %+v", m)
	}
	// Replying marks the child's message read.
	e.do("GET", "/api/v1/family", ptok, nil, 200, &fam)
	if fam.Children[0].UnreadMessages != 0 {
		t.Fatalf("unread after reply = %d", fam.Children[0].UnreadMessages)
	}

	var list []model.Message
	e.do("GET", "/api/v1/device/messages", dtok, nil, 200, &list)
	if len(list) != 2 || list[0].From != "child" || !list[0].Read || list[1].From != "parent" || list[1].Read {
		t.Fatalf("device list %+v", list)
	}
	e.do("POST", "/api/v1/device/messages/read", dtok, nil, 204, nil)
	e.do("GET", "/api/v1/children/"+cid+"/messages", ptok, nil, 200, &list)
	if !list[1].Read {
		t.Fatal("parent message should be read by the child now")
	}
	e.do("POST", "/api/v1/children/"+cid+"/messages/read", ptok, nil, 204, nil)
}

func TestChatFloodGuard(t *testing.T) {
	e := newEnv(t)
	_, _, dtok, _ := e.setupFamily()
	for i := 0; i < 30; i++ {
		e.do("POST", "/api/v1/device/messages", dtok, map[string]any{"text": "سلام"}, 201, nil)
	}
	e.do("POST", "/api/v1/device/messages", dtok, map[string]any{"text": "سلام"}, 400, nil)
}

func TestFullLockAndContacts(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()
	var sum ChildSummary
	e.do("POST", "/api/v1/children/"+cid+"/full-lock", ptok, map[string]any{"on": true}, 200, &sum)
	if !sum.FullLock || sum.Locked {
		t.Fatalf("summary %+v", sum)
	}
	var pol Policy
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &pol)
	if !pol.Rules.FullLock {
		t.Fatal("policy must carry full_lock")
	}

	rules := pol.Rules
	rules.Contacts = []model.Contact{{Name: "مامان", Phone: "+989121234567"}}
	e.do("PUT", "/api/v1/children/"+cid+"/rules", ptok, rules, 200, nil)
	rules.Contacts = []model.Contact{{Name: "x", Phone: "0912-123"}}
	e.do("PUT", "/api/v1/children/"+cid+"/rules", ptok, rules, 400, nil)
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &pol)
	if len(pol.Rules.Contacts) != 1 || pol.Rules.Contacts[0].Phone != "+989121234567" {
		t.Fatalf("contacts %+v", pol.Rules.Contacts)
	}
}
