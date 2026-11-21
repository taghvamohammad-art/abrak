package api

import (
	"testing"
	"time"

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

func TestSecondParentJoinsWithInvite(t *testing.T) {
	e := newEnv(t)
	ptok, cid, _, _ := e.setupFamily()

	var inv struct{ Code string }
	e.do("POST", "/api/v1/family/invite", ptok, nil, 200, &inv)
	if len(inv.Code) != 8 {
		t.Fatalf("invite %q", inv.Code)
	}
	var reg struct {
		Token    string
		FamilyID string `json:"family_id"`
	}
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": inv.Code, "name": "مامان"}, 200, &reg)
	// Single use.
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": inv.Code, "name": "x"}, 400, nil)

	// Same family: sees the child and can act on it.
	e.do("GET", "/api/v1/children/"+cid, reg.Token, nil, 200, nil)
	var fam struct {
		Parents []ParentInfo `json:"parents"`
		Me      string       `json:"me"`
	}
	e.do("GET", "/api/v1/family", reg.Token, nil, 200, &fam)
	if len(fam.Parents) != 2 || fam.Parents[1].Name != "مامان" || fam.Me != fam.Parents[1].ID {
		t.Fatalf("parents %+v me %s", fam.Parents, fam.Me)
	}

	// Removing her phone signs it out; nobody can remove themselves.
	e.do("DELETE", "/api/v1/parents/"+fam.Parents[1].ID, reg.Token, nil, 400, nil)
	e.do("DELETE", "/api/v1/parents/"+fam.Parents[1].ID, ptok, nil, 204, nil)
	e.do("GET", "/api/v1/family", reg.Token, nil, 401, nil)
}

func TestInviteExpires(t *testing.T) {
	e := newEnv(t)
	ptok, _, _, _ := e.setupFamily()
	var inv struct{ Code string }
	e.do("POST", "/api/v1/family/invite", ptok, nil, 200, &inv)
	e.clk.Add(25 * time.Hour)
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": inv.Code, "name": "دیر"}, 400, nil)
}

func TestNewFamilyCodeOwnerOnly(t *testing.T) {
	e := newEnv(t)
	ptok, cid, _, _ := e.setupFamily()

	var code struct{ Code string }
	e.do("POST", "/api/v1/family/invite", ptok, map[string]any{"new_family": true}, 200, &code)
	var other struct{ Token string }
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": code.Code, "name": "علی", "family_name": "خانواده‌ی رضایی"}, 200, &other)

	// A separate family: nothing of the first one is visible.
	var fam struct {
		Family   struct{ Name string }
		Children []ChildSummary `json:"children"`
		Owner    bool           `json:"owner"`
	}
	e.do("GET", "/api/v1/family", other.Token, nil, 200, &fam)
	if fam.Family.Name != "خانواده‌ی رضایی" || len(fam.Children) != 0 || fam.Owner {
		t.Fatalf("new family %+v", fam)
	}
	e.do("GET", "/api/v1/children/"+cid, other.Token, nil, 404, nil)
	// Only the owner makes new-family codes; anyone can invite to their own family.
	e.do("POST", "/api/v1/family/invite", other.Token, map[string]any{"new_family": true}, 403, nil)
	e.do("POST", "/api/v1/family/invite", other.Token, nil, 200, nil)
	e.do("GET", "/api/v1/family", ptok, nil, 200, &fam)
	if !fam.Owner || len(fam.Children) != 1 {
		t.Fatalf("owner family %+v", fam)
	}
}

func TestSleepingWindow(t *testing.T) {
	tehran, _ := time.LoadLocation("Asia/Tehran")
	at := func(s string) time.Time {
		v, _ := time.ParseInLocation("2006-01-02 15:04", s, tehran)
		return v
	}
	night := []model.Schedule{{Kind: "sleep", Start: "22:00", End: "07:00", Days: []int{4}}} // Thursday nights only
	cases := map[string]bool{
		"2026-11-12 21:59": false,
		"2026-11-12 22:00": true, // Thursday evening
		"2026-11-13 06:59": true, // Friday morning belongs to Thursday's night
		"2026-11-13 07:00": false,
		"2026-11-13 23:00": false, // Friday night: not listed
	}
	for s, want := range cases {
		if got := sleeping(night, at(s)); got != want {
			t.Errorf("%s: %v, want %v", s, got, want)
		}
	}
	if sleeping([]model.Schedule{{Kind: "school", Start: "07:00", End: "13:00"}}, at("2026-11-12 08:00")) {
		t.Error("only sleep schedules count")
	}
}

func TestServerUpdateOwnerOnly(t *testing.T) {
	e := newEnv(t)
	ptok, _, _, _ := e.setupFamily()
	var v struct {
		Version   string    `json:"version"`
		CanUpdate bool      `json:"can_update"`
		Available *struct{} `json:"available"`
	}
	e.do("GET", "/api/v1/server/version", ptok, nil, 200, &v)
	if v.CanUpdate || v.Available != nil {
		t.Fatalf("no mirror in tests: %+v", v)
	}
	e.do("POST", "/api/v1/server/update", ptok, nil, 409, nil)

	// Another parent (even of the same family) can't see or update the server.
	var inv struct{ Code string }
	e.do("POST", "/api/v1/family/invite", ptok, nil, 200, &inv)
	var other struct{ Token string }
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": inv.Code, "name": "مامان"}, 200, &other)
	e.do("GET", "/api/v1/server/version", other.Token, nil, 403, nil)
	e.do("POST", "/api/v1/server/update", other.Token, nil, 403, nil)
}

// The parents' own chat: "parents" in place of a child id; the child never sees it.
func TestParentsChat(t *testing.T) {
	e := newEnv(t)
	dad, _, dtok, _ := e.setupFamily()
	var inv struct{ Code string }
	e.do("POST", "/api/v1/family/invite", dad, map[string]any{}, 200, &inv)
	var reg struct{ Token string }
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": inv.Code, "name": "مامان"}, 200, &reg)
	mom := reg.Token

	var m model.Message
	e.do("POST", "/api/v1/children/parents/messages", dad, map[string]any{"text": "نون بگیر"}, 201, &m)
	if m.ParentID == "" || m.From != "parent" {
		t.Fatalf("message %+v", m)
	}
	var fam struct {
		ParentsUnread int `json:"parents_unread"`
	}
	e.do("GET", "/api/v1/family", mom, nil, 200, &fam)
	if fam.ParentsUnread != 1 {
		t.Fatalf("mom unread %d", fam.ParentsUnread)
	}
	e.do("GET", "/api/v1/family", dad, nil, 200, &fam)
	if fam.ParentsUnread != 0 {
		t.Fatalf("dad unread %d (his own message)", fam.ParentsUnread)
	}
	e.do("POST", "/api/v1/children/parents/messages/read", mom, nil, 204, nil)
	var list []model.Message
	e.do("GET", "/api/v1/children/parents/messages", dad, nil, 200, &list)
	if len(list) != 1 || !list[0].Read {
		t.Fatalf("dad sees %+v", list)
	}
	var kid []model.Message
	e.do("GET", "/api/v1/device/messages", dtok, nil, 200, &kid)
	if len(kid) != 0 {
		t.Fatalf("child sees the parents' chat: %+v", kid)
	}
}
