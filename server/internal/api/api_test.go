package api

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
	"github.com/taghvamohammad-art/abrak/server/internal/store"
)

type clock struct {
	mu sync.Mutex
	t  time.Time
}

func (c *clock) Now() time.Time      { c.mu.Lock(); defer c.mu.Unlock(); return c.t }
func (c *clock) Add(d time.Duration) { c.mu.Lock(); c.t = c.t.Add(d); c.mu.Unlock() }

type env struct {
	t     *testing.T
	srv   *Server
	ts    *httptest.Server
	clk   *clock
	setup string
}

func newEnv(t *testing.T) *env {
	t.Helper()
	st, err := store.Open(filepath.Join(t.TempDir(), "state.json"))
	if err != nil {
		t.Fatal(err)
	}
	// 10:00 Tehran time.
	clk := &clock{t: time.Date(2026, 11, 12, 6, 30, 0, 0, time.UTC)}
	s := New(Config{Now: clk.Now, OfflineAfter: 30 * time.Minute}, st, nil)
	code, err := s.EnsureSetupCode()
	if err != nil || len(code) != 8 {
		t.Fatalf("setup code %q %v", code, err)
	}
	ts := httptest.NewServer(s.Handler())
	t.Cleanup(ts.Close)
	return &env{t: t, srv: s, ts: ts, clk: clk, setup: code}
}

func (e *env) do(method, path, tok string, body any, want int, out any) {
	e.t.Helper()
	var rd *bytes.Reader
	if body != nil {
		b, _ := json.Marshal(body)
		rd = bytes.NewReader(b)
	} else {
		rd = bytes.NewReader(nil)
	}
	req, _ := http.NewRequest(method, e.ts.URL+path, rd)
	if tok != "" {
		req.Header.Set("Authorization", "Bearer "+tok)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		e.t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != want {
		var m map[string]any
		json.NewDecoder(resp.Body).Decode(&m)
		e.t.Fatalf("%s %s: status %d, want %d (%v)", method, path, resp.StatusCode, want, m)
	}
	if out != nil {
		if err := json.NewDecoder(resp.Body).Decode(out); err != nil {
			e.t.Fatalf("decode %s: %v", path, err)
		}
	}
}

// setupFamily registers a parent, a child and a paired device.
func (e *env) setupFamily() (parentTok, childID, devTok, devID string) {
	var reg struct{ Token string }
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": e.setup, "name": "بابا"}, 200, &reg)
	var ch ChildSummary
	e.do("POST", "/api/v1/children", reg.Token, map[string]any{"name": "آرین", "daily_limit_min": 120}, 201, &ch)
	var pr struct{ Code string }
	e.do("POST", "/api/v1/children/"+ch.ID+"/pairing", reg.Token, nil, 200, &pr)
	var pair struct {
		Token    string
		DeviceID string `json:"device_id"`
		Policy   Policy
	}
	e.do("POST", "/api/v1/device/pair", "", map[string]any{"code": pr.Code, "model": "SM-A546", "android_sdk": 34, "mode": "full"}, 200, &pair)
	if pair.Policy.Rules.DailyLimitMin != 120 || pair.Policy.ChildName != "آرین" || pair.Policy.Date != "2026-11-12" {
		e.t.Fatalf("bad initial policy %+v", pair.Policy)
	}
	return reg.Token, ch.ID, pair.Token, pair.DeviceID
}

func TestSetupCodeSingleUse(t *testing.T) {
	e := newEnv(t)
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": "00000000", "name": "x"}, 400, nil)
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": e.setup, "name": "x"}, 200, nil)
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": e.setup, "name": "y"}, 400, nil)
	if code, _ := e.srv.EnsureSetupCode(); code != "" {
		t.Fatal("setup code must not reappear once a parent exists")
	}
}

func TestAuthRequired(t *testing.T) {
	e := newEnv(t)
	e.do("GET", "/api/v1/family", "", nil, 401, nil)
	e.do("GET", "/api/v1/family", "nope", nil, 401, nil)
	e.do("GET", "/api/v1/device/policy", "nope", nil, 401, nil)
}

func TestPairingCodeOneTimeAndExpiry(t *testing.T) {
	e := newEnv(t)
	ptok, cid, _, _ := e.setupFamily()
	var pr struct{ Code string }
	e.do("POST", "/api/v1/children/"+cid+"/pairing", ptok, nil, 200, &pr)
	e.clk.Add(11 * time.Minute)
	e.do("POST", "/api/v1/device/pair", "", map[string]any{"code": pr.Code, "mode": "light"}, 400, nil)
}

func TestPairingBruteForceLimited(t *testing.T) {
	e := newEnv(t)
	for i := 0; i < 10; i++ {
		e.do("POST", "/api/v1/device/pair", "", map[string]any{"code": "123456", "mode": "full"}, 400, nil)
	}
	e.do("POST", "/api/v1/device/pair", "", map[string]any{"code": "123456", "mode": "full"}, 429, nil)
}

func TestAdjustAndRemaining(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()

	e.do("POST", "/api/v1/device/heartbeat", dtok, map[string]any{
		"policy_version": 1, "date": "2026-11-12", "used_min": 30,
		"apps": map[string]int{"com.google.android.youtube": 20}, "permissions_ok": true,
		"device_time": e.clk.Now().UnixMilli(), "battery": 80,
	}, 200, nil)

	var sum ChildSummary
	e.do("POST", "/api/v1/children/"+cid+"/adjust", ptok, map[string]any{"minutes": 15}, 200, &sum)
	if sum.LimitMin != 135 || sum.UsedMin != 30 || sum.RemainingMin != 105 {
		t.Fatalf("summary %+v", sum)
	}
	if sum.PolicyVersion != 2 || sum.Devices[0].Applied {
		t.Fatalf("version/applied %+v", sum)
	}
	var p Policy
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &p)
	if p.TodayExtraMin != 15 || p.Version != 2 {
		t.Fatalf("policy %+v", p)
	}
	// Removing more than the limit floors at zero total.
	e.do("POST", "/api/v1/children/"+cid+"/adjust", ptok, map[string]any{"minutes": -500}, 200, &sum)
	if sum.LimitMin != 0 || sum.RemainingMin != 0 {
		t.Fatalf("floor %+v", sum)
	}
	// Tomorrow the adjustment no longer applies.
	e.clk.Add(24 * time.Hour)
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &p)
	if p.TodayExtraMin != 0 || p.Date != "2026-11-13" {
		t.Fatalf("next day %+v", p)
	}
}

func TestUsageNeverDecreases(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()
	hb := func(used int) {
		e.do("POST", "/api/v1/device/heartbeat", dtok, map[string]any{
			"policy_version": 1, "date": "2026-11-12", "used_min": used, "permissions_ok": true,
			"device_time": e.clk.Now().UnixMilli(),
		}, 200, nil)
	}
	hb(50)
	hb(10) // e.g. app data wiped
	var c ChildSummary
	e.do("GET", "/api/v1/children/"+cid, ptok, nil, 200, &c)
	if c.UsedMin != 50 {
		t.Fatalf("used %d", c.UsedMin)
	}
}

func TestRequestApproveFlow(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()
	var q model.TimeRequest
	e.do("POST", "/api/v1/device/requests", dtok, map[string]any{"minutes": 30, "reason": "تکلیف"}, 201, &q)
	e.do("POST", "/api/v1/device/requests", dtok, map[string]any{"minutes": 30}, 400, nil) // one pending at a time
	var fam struct {
		Requests []model.TimeRequest `json:"pending_requests"`
	}
	e.do("GET", "/api/v1/family", ptok, nil, 200, &fam)
	if len(fam.Requests) != 1 {
		t.Fatalf("pending %d", len(fam.Requests))
	}
	e.do("POST", "/api/v1/requests/"+q.ID+"/approve", ptok, map[string]any{"minutes": 15}, 200, &q)
	if q.Status != model.ReqApproved || q.Granted != 15 {
		t.Fatalf("request %+v", q)
	}
	e.do("POST", "/api/v1/requests/"+q.ID+"/deny", ptok, nil, 400, nil)
	var c ChildSummary
	e.do("GET", "/api/v1/children/"+cid, ptok, nil, 200, &c)
	if c.LimitMin != 135 {
		t.Fatalf("limit %d", c.LimitMin)
	}
}

func TestRulesValidation(t *testing.T) {
	e := newEnv(t)
	ptok, cid, _, _ := e.setupFamily()
	bad := []model.Rules{
		{DailyLimitMin: -1},
		{DailyLimitMin: 60, Schedules: []model.Schedule{{Start: "25:00", End: "07:00"}}},
		{DailyLimitMin: 60, Apps: []model.AppRule{{Package: "not a pkg", Mode: "allow"}}},
		{DailyLimitMin: 60, Apps: []model.AppRule{{Package: "com.x.y", Mode: "maybe"}}},
		{DailyLimitMin: 60, Apps: []model.AppRule{{Package: "com.x.y", Mode: "allow"}, {Package: "com.x.y", Mode: "block"}}},
	}
	for i, r := range bad {
		req, _ := json.Marshal(r)
		_ = req
		e.do("PUT", "/api/v1/children/"+cid+"/rules", ptok, r, 400, nil)
		_ = i
	}
	good := model.Rules{DailyLimitMin: 90, Apps: []model.AppRule{{Package: "com.google.android.youtube", Mode: "limit", LimitMin: 30}}}
	var sum ChildSummary
	e.do("PUT", "/api/v1/children/"+cid+"/rules", ptok, good, 200, &sum)
	if sum.LimitMin != 90 {
		t.Fatalf("limit %d", sum.LimitMin)
	}
}

func TestOtherFamilyIsolated(t *testing.T) {
	e := newEnv(t)
	_, cid, _, _ := e.setupFamily()
	// Fabricate a second family's parent directly in the store.
	tok := newToken()
	e.srv.st.Update(func(st *model.State) error {
		st.Families["fam_b"] = &model.Family{ID: "fam_b"}
		st.Parents["par_b"] = &model.Parent{ID: "par_b", FamilyID: "fam_b", TokenHash: hashToken(tok)}
		return nil
	})
	e.do("GET", "/api/v1/children/"+cid, tok, nil, 404, nil)
	e.do("POST", "/api/v1/children/"+cid+"/adjust", tok, map[string]any{"minutes": 60}, 404, nil)
}

func TestClockSkewAndPermissionAlerts(t *testing.T) {
	e := newEnv(t)
	ptok, _, dtok, _ := e.setupFamily()
	alertTypes := func() map[string]int {
		var alerts []model.Alert
		e.do("GET", "/api/v1/alerts", ptok, nil, 200, &alerts)
		types := map[string]int{}
		for _, a := range alerts {
			types[a.Type]++
		}
		return types
	}
	hb := func(ok bool, skew time.Duration) {
		e.do("POST", "/api/v1/device/heartbeat", dtok, map[string]any{
			"policy_version": 1, "date": "2026-11-12", "used_min": 1, "permissions_ok": ok,
			"device_time": e.clk.Now().Add(skew).UnixMilli(),
		}, 200, nil)
	}

	// Right after pairing the parent hasn't granted usage access yet: no alert.
	hb(false, -3*time.Hour)
	if types := alertTypes(); types["clock_changed"] != 1 || types["permissions_revoked"] != 0 {
		t.Fatalf("after first heartbeat: %v", types)
	}
	// Once permissions were seen working, losing them is reported (once).
	hb(true, 0)
	hb(false, 0)
	hb(false, 0)
	if types := alertTypes(); types["permissions_revoked"] != 1 {
		t.Fatalf("after revoke: %v", types)
	}
}

// A phone going quiet (or coming back) is not an alert.
func TestNoOfflineAlerts(t *testing.T) {
	e := newEnv(t)
	ptok, _, dtok, _ := e.setupFamily()
	e.clk.Add(3 * time.Hour)
	e.srv.monitorOnce()
	e.do("POST", "/api/v1/device/heartbeat", dtok, map[string]any{
		"policy_version": 1, "date": e.clk.Now().Format("2006-01-02"), "used_min": 0,
		"apps": map[string]int{}, "permissions_ok": true, "device_time": e.clk.Now().UnixMilli(),
	}, 200, nil)
	var alerts []model.Alert
	e.do("GET", "/api/v1/alerts", ptok, nil, 200, &alerts)
	n := 0
	for _, a := range alerts {
		if a.Type == "offline" || a.Type == "back_online" {
			n++
		}
	}
	if n != 0 {
		t.Fatalf("offline alerts %d", n)
	}
}

func TestUnpairGives401(t *testing.T) {
	e := newEnv(t)
	ptok, _, dtok, did := e.setupFamily()
	e.do("DELETE", "/api/v1/devices/"+did, ptok, nil, 204, nil)
	e.do("GET", "/api/v1/device/policy", dtok, nil, 401, nil)
}

func TestDeviceEventStreamGetsPolicyPush(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	req, _ := http.NewRequestWithContext(ctx, "GET", e.ts.URL+"/api/v1/device/events", nil)
	req.Header.Set("Authorization", "Bearer "+dtok)
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	sc := bufio.NewScanner(resp.Body)
	next := func() string {
		for sc.Scan() {
			if d, ok := strings.CutPrefix(sc.Text(), "data: "); ok {
				return d
			}
		}
		t.Fatal("stream ended")
		return ""
	}
	if hello := next(); !strings.Contains(hello, `"version":1`) {
		t.Fatalf("hello %s", hello)
	}
	e.do("POST", "/api/v1/children/"+cid+"/lock", ptok, map[string]any{"on": true}, 200, nil)
	if ev := next(); !strings.Contains(ev, `"type":"policy"`) || !strings.Contains(ev, `"version":2`) {
		t.Fatalf("event %s", ev)
	}
}

func TestInstalledAppsReported(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()
	e.do("PUT", "/api/v1/device/apps", dtok, map[string]any{"apps": []map[string]any{
		{"package": "com.google.android.youtube", "label": "YouTube"},
		{"package": "bad pkg", "label": "x"},
		{"package": "com.google.android.youtube", "label": "dup"},
	}}, 204, nil)
	var c struct {
		Installed []model.InstalledApp `json:"installed"`
	}
	e.do("GET", "/api/v1/children/"+cid, ptok, nil, 200, &c)
	if len(c.Installed) != 1 || c.Installed[0].Label != "YouTube" {
		t.Fatalf("installed %+v", c.Installed)
	}
}

func TestStorePersists(t *testing.T) {
	dir := t.TempDir()
	st, _ := store.Open(filepath.Join(dir, "state.json"))
	st.Update(func(s *model.State) error {
		s.Families["f"] = &model.Family{ID: "f", Name: "خانواده"}
		return nil
	})
	st2, err := store.Open(filepath.Join(dir, "state.json"))
	if err != nil {
		t.Fatal(err)
	}
	st2.View(func(s *model.State) error {
		if s.Families["f"] == nil || s.Families["f"].Name != "خانواده" {
			t.Fatal("not persisted")
		}
		return nil
	})
}

func TestRemoteAppUpdate(t *testing.T) {
	e := newEnv(t)
	ptok, _, dtok, did := e.setupFamily()
	hb := func() map[string]any {
		var out map[string]any
		e.do("POST", "/api/v1/device/heartbeat", dtok, map[string]any{
			"policy_version": 1, "date": e.clk.Now().Format("2006-01-02"), "used_min": 0,
			"apps": map[string]int{}, "permissions_ok": true, "device_time": e.clk.Now().UnixMilli(),
		}, 200, &out)
		return out
	}
	if hb()["update"] != nil {
		t.Fatal("update before any request")
	}
	var r map[string]any
	e.do("POST", "/api/v1/devices/"+did+"/update", ptok, nil, 202, &r)
	if r["online"] != false {
		t.Fatalf("reply %v", r)
	}
	if hb()["update"] != true {
		t.Fatal("heartbeat did not carry the update request")
	}
	if hb()["update"] != nil {
		t.Fatal("update request delivered twice")
	}
	e.do("POST", "/api/v1/devices/"+did+"/update", "", nil, 401, nil)
	e.do("POST", "/api/v1/devices/nope/update", ptok, nil, 404, nil)
}

// Once the parent says no, the child can't ask again until tomorrow.
func TestDeniedRequestClosesTheDay(t *testing.T) {
	e := newEnv(t)
	ptok, _, dtok, _ := e.setupFamily()
	var q model.TimeRequest
	e.do("POST", "/api/v1/device/requests", dtok, map[string]any{"minutes": 15}, 201, &q)
	e.do("POST", "/api/v1/requests/"+q.ID+"/deny", ptok, nil, 200, nil)
	var p Policy
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &p)
	if !p.RequestsClosed {
		t.Fatal("policy should say requests are closed")
	}
	e.do("POST", "/api/v1/device/requests", dtok, map[string]any{"minutes": 15}, 400, nil)

	e.clk.Add(24 * time.Hour)
	var next Policy
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &next)
	if next.RequestsClosed {
		t.Fatal("next day requests should be open again")
	}
	e.do("POST", "/api/v1/device/requests", dtok, map[string]any{"minutes": 15}, 201, nil)
}

// A shared TV is a profile of kind "tv" with its own defaults.
func TestTVProfile(t *testing.T) {
	e := newEnv(t)
	ptok, _, _, _ := e.setupFamily()
	e.do("POST", "/api/v1/children", ptok, map[string]any{"name": "x", "kind": "fridge"}, 400, nil)
	var tv ChildSummary
	e.do("POST", "/api/v1/children", ptok, map[string]any{"name": "تلویزیون", "kind": "tv"}, 201, &tv)
	if tv.Kind != "tv" {
		t.Fatalf("summary kind %q", tv.Kind)
	}
	var pr struct{ Code string }
	e.do("POST", "/api/v1/children/"+tv.ID+"/pairing", ptok, nil, 200, &pr)
	var pair struct{ Policy Policy }
	e.do("POST", "/api/v1/device/pair", "", map[string]any{"code": pr.Code, "model": "BRAVIA 4K VH22", "android_sdk": 31, "mode": "full"}, 200, &pair)
	if pair.Policy.Kind != "tv" || pair.Policy.Rules.DailyLimitMin != 120 || len(pair.Policy.Rules.Apps) != 0 {
		t.Fatalf("tv policy %+v", pair.Policy)
	}
}

// "Where is it now?": the parent asks, the phone answers, the summary shows it.
func TestLocate(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()
	var r map[string]any
	e.do("POST", "/api/v1/children/"+cid+"/locate", ptok, nil, 202, &r)
	if r["devices"].(float64) != 1 {
		t.Fatalf("locate reply %v", r)
	}
	e.do("POST", "/api/v1/device/location", dtok, map[string]any{"lat": 91, "lon": 0}, 400, nil)
	e.do("POST", "/api/v1/device/location", dtok, map[string]any{
		"lat": 35.7, "lon": 51.4, "accuracy_m": 12, "provider": "gps", "time": e.clk.Now().UnixMilli(),
	}, 204, nil)
	// A later failure keeps the last good position, flagged.
	e.do("POST", "/api/v1/device/location", dtok, map[string]any{"error": "off"}, 204, nil)
	var c ChildSummary
	e.do("GET", "/api/v1/children/"+cid, ptok, nil, 200, &c)
	loc := c.Devices[0].Location
	if loc == nil || loc.Lat != 35.7 || loc.AccuracyM != 12 || loc.Error != "off" {
		t.Fatalf("location %+v", loc)
	}
}

func TestRenameMe(t *testing.T) {
	e := newEnv(t)
	ptok, _, dtok, _ := e.setupFamily()
	var before Policy
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &before)
	e.do("PATCH", "/api/v1/parent/me", ptok, map[string]any{"name": "  "}, 400, nil)
	e.do("PATCH", "/api/v1/parent/me", ptok, map[string]any{"name": "بابا محمد"}, 200, nil)
	var after Policy
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &after)
	if after.Version <= before.Version || after.Parents[0].Name != "بابا محمد" {
		t.Fatalf("policy %d→%d %+v", before.Version, after.Version, after.Parents)
	}
}

// Only the family's first parent may remove another parent or a child's phone.
func TestFamilyAdmin(t *testing.T) {
	e := newEnv(t)
	dad, _, _, did := e.setupFamily()
	var inv struct{ Code string }
	e.do("POST", "/api/v1/family/invite", dad, map[string]any{}, 200, &inv)
	var reg struct{ Token string }
	e.do("POST", "/api/v1/parent/register", "", map[string]any{"setup_code": inv.Code, "name": "مامان"}, 200, &reg)
	mom := reg.Token
	var fam struct {
		Admin   string
		Me      string
		Parents []struct{ ID, Name string }
	}
	e.do("GET", "/api/v1/family", mom, nil, 200, &fam)
	var dadID string
	for _, p := range fam.Parents {
		if p.Name == "بابا" {
			dadID = p.ID
		}
	}
	if fam.Admin != dadID || fam.Me == dadID {
		t.Fatalf("admin %q dad %q me %q", fam.Admin, dadID, fam.Me)
	}
	e.do("DELETE", "/api/v1/parents/"+dadID, mom, nil, 403, nil)
	e.do("DELETE", "/api/v1/devices/"+did, mom, nil, 403, nil)
	e.do("DELETE", "/api/v1/parents/"+fam.Me, dad, nil, 204, nil)
}

// "Parents watching": the policy carries the window; 0 ends it early.
func TestParentsWatching(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()
	e.do("POST", "/api/v1/children/"+cid+"/free", ptok, map[string]any{"minutes": 800}, 400, nil)
	e.do("POST", "/api/v1/children/"+cid+"/free", ptok, map[string]any{"minutes": 90}, 200, nil)
	var pol Policy
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &pol)
	if pol.FreeFrom == 0 || pol.FreeUntil-pol.FreeFrom != 90*60_000 {
		t.Fatalf("window %d..%d", pol.FreeFrom, pol.FreeUntil)
	}
	var sum ChildSummary
	e.do("GET", "/api/v1/children/"+cid, ptok, nil, 200, &sum)
	if sum.FreeUntil != pol.FreeUntil {
		t.Fatalf("summary free_until %d, want %d", sum.FreeUntil, pol.FreeUntil)
	}
	e.do("POST", "/api/v1/children/"+cid+"/free", ptok, map[string]any{"minutes": 0}, 200, nil)
	var ended Policy
	e.do("GET", "/api/v1/device/policy", dtok, nil, 200, &ended)
	if ended.FreeFrom != pol.FreeFrom || ended.FreeUntil >= pol.FreeUntil || ended.Version <= pol.Version {
		t.Fatalf("ended %+v vs %+v", ended, pol)
	}
}
