package api

import (
	"fmt"
	"log"
	"net/http"
	"slices"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

// POST /api/v1/device/pair {code, model, android_sdk, mode}
func (s *Server) handlePair(w http.ResponseWriter, r *http.Request) {
	if !s.limiter.allow("pair:"+clientIP(r), s.cfg.Now()) {
		writeErr(w, http.StatusTooManyRequests, "too many attempts, try later")
		return
	}
	var in struct {
		Code    string `json:"code"`
		Model   string `json:"model"`
		Android int    `json:"android_sdk"`
		Mode    string `json:"mode"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	if in.Mode != "full" && in.Mode != "light" {
		writeErr(w, http.StatusBadRequest, "mode must be full or light")
		return
	}
	tok := newToken()
	var d model.Device
	var policy Policy
	var familyID string
	err := s.st.Update(func(st *model.State) error {
		now := s.cfg.Now()
		pr := st.Pairings[strings.TrimSpace(in.Code)]
		if pr == nil || now.After(pr.Expires) {
			return invalid("invalid or expired pairing code")
		}
		c := st.Children[pr.ChildID]
		if c == nil {
			return invalid("invalid or expired pairing code")
		}
		delete(st.Pairings, pr.Code)
		d = model.Device{
			ID: newID("dev"), ChildID: c.ID, TokenHash: hashToken(tok),
			Model: truncate(in.Model, 80), Android: in.Android, Mode: in.Mode,
			Created: now, LastSeen: now,
		}
		// Unknown until the first heartbeat: the phone usually pairs before the
		// parent grants usage access, and that must not raise "permissions revoked".
		d.Status.PermissionsOK = false
		st.Devices[d.ID] = &d
		policy = s.buildPolicy(st, c)
		familyID = c.FamilyID
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.hub.PublishFamily(familyID, Event{Type: "status", ChildID: d.ChildID})
	writeJSON(w, http.StatusOK, map[string]any{"token": tok, "device_id": d.ID, "policy": policy})
}

func (s *Server) handlePolicy(w http.ResponseWriter, r *http.Request, d model.Device) {
	var p Policy
	err := s.st.View(func(st *model.State) error {
		c := st.Children[d.ChildID]
		if c == nil {
			return errNotFound
		}
		p = s.buildPolicy(st, c)
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, p)
}

type heartbeat struct {
	PolicyVersion int64             `json:"policy_version"`
	Date          string            `json:"date"`
	UsedMin       int               `json:"used_min"`
	Apps          map[string]int    `json:"apps"`
	Foreground    string            `json:"foreground"`
	Battery       int               `json:"battery"`
	PermissionsOK bool              `json:"permissions_ok"`
	DeviceTime    int64             `json:"device_time"` // unix ms
	AppVersion    int               `json:"app_version"`
	Mode          string            `json:"mode"`
	Labels        map[string]string `json:"labels"`
	// Acks: this ابرک confirms what it applied, so a PIN or an uninstall is
	// kept and sent again until confirmed (a lost reply used to lose it).
	// Older versions don't confirm; for them it goes out once as before.
	Acks bool `json:"acks"`
	// TV: this ابرک runs on a TV (ابرک 126+).
	TV          bool     `json:"tv"`
	PinApplied  bool     `json:"pin_applied"`
	Uninstalled []string `json:"uninstalled"`
}

// POST /api/v1/device/heartbeat — sent every minute while the screen is on
// and every 15 minutes otherwise.
func (s *Server) handleHeartbeat(w http.ResponseWriter, r *http.Request, d model.Device) {
	var hb heartbeat
	if err := readJSON(r, &hb); err != nil {
		writeStoreErr(w, err)
		return
	}
	if _, err := time.Parse("2006-01-02", hb.Date); err != nil {
		writeErr(w, http.StatusBadRequest, "date must be YYYY-MM-DD")
		return
	}
	if len(hb.Apps) > 500 || len(hb.Labels) > 500 {
		writeErr(w, http.StatusBadRequest, "too many apps")
		return
	}
	var ver int64
	var familyID string
	var alerted, update bool
	var pin string
	var uninstall []string
	now := s.cfg.Now()
	err := s.st.Update(func(st *model.State) error {
		dev := st.Devices[d.ID]
		c := st.Children[d.ChildID]
		if dev == nil || c == nil {
			return errNotFound
		}
		familyID = c.FamilyID
		today := s.today(st, c.FamilyID)
		yesterday := s.cfg.Now().In(s.loc(st, c.FamilyID)).AddDate(0, 0, -1).Format("2006-01-02")

		skew := 0
		if hb.DeviceTime > 0 {
			skew = int((hb.DeviceTime - now.UnixMilli()) / 1000)
		}
		const maxSkew = 10 * 60
		wasSkewed := abs(dev.Status.ClockSkewSec) > maxSkew
		if abs(skew) > maxSkew && !wasSkewed {
			addAlert(st, now, c.ID, d.ID, "clock_changed",
				fmt.Sprintf("ساعت گوشی %d دقیقه با ساعت واقعی فرق دارد", skew/60))
			alerted = true
		}
		if dev.Status.PermissionsOK && !hb.PermissionsOK {
			addAlert(st, now, c.ID, d.ID, "permissions_revoked", "یکی از دسترسی‌های لازم ابرک غیرفعال شده")
			alerted = true
		}

		// Usage is only trusted for today or yesterday (late upload after midnight).
		if hb.Date == today || hb.Date == yesterday {
			if c.History == nil {
				c.History = map[string]model.DayUsage{}
			}
			apps := map[string]int{}
			for k, v := range hb.Apps {
				if pkgRe.MatchString(k) && v >= 0 && v <= 1440 {
					apps[k] = v
				}
			}
			// Never let a heartbeat lower the recorded usage for a day: a
			// reinstall or data wipe must not hand out fresh minutes.
			if old, ok := c.History[hb.Date]; ok && old.UsedMin > hb.UsedMin {
				hb.UsedMin = old.UsedMin
			}
			c.History[hb.Date] = model.DayUsage{UsedMin: clamp(hb.UsedMin, 0, 1440), Apps: apps}
		}

		// A TV paired to an ordinary profile, the TV being its only device: the
		// profile is the family TV. Its "tv" kind is lost when an older server
		// (from before TVs) rewrote the state after a rollback, and then
		// کودک‌بان showed the TV as a child's phone. Rules are left as they are.
		if hb.TV && c.Kind == "" {
			n := 0
			for _, x := range st.Devices {
				if x.ChildID == c.ID {
					n++
				}
			}
			if n == 1 {
				c.Kind = model.KindTV
				c.PolicyVer++
				log.Printf("child %s: marked as TV (its only device is a TV)", c.ID)
			}
		}

		dev.LastSeen = now
		dev.OfflineAlerted = false
		update = dev.UpdateWanted
		dev.UpdateWanted = false
		if hb.Acks {
			if hb.PinApplied {
				dev.PendingPin = ""
			}
			var left []string
			for _, p := range dev.PendingUninstall {
				if !slices.Contains(hb.Uninstalled, p) {
					left = append(left, p)
				}
			}
			dev.PendingUninstall = left
			pin, uninstall = dev.PendingPin, slices.Clone(dev.PendingUninstall)
		} else {
			pin = dev.PendingPin
			dev.PendingPin = ""
			uninstall = dev.PendingUninstall
			dev.PendingUninstall = nil
		}
		dev.AppliedVer = hb.PolicyVersion
		if hb.Mode == "full" || hb.Mode == "light" {
			dev.Mode = hb.Mode
		}
		dev.Status = model.DeviceStatus{
			Date: hb.Date, UsedMin: hb.UsedMin, Apps: hb.Apps,
			Foreground: truncate(hb.Foreground, 120), Battery: clamp(hb.Battery, -1, 100),
			PermissionsOK: hb.PermissionsOK, ClockSkewSec: skew, AppVersion: hb.AppVersion,
			Labels: cleanLabels(hb.Labels),
		}
		ver = c.PolicyVer
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	ev := "status"
	if alerted {
		ev = "alert"
	}
	s.hub.PublishFamily(familyID, Event{Type: ev, ChildID: d.ChildID})
	// The phone also learns server time here; if policy_version is newer than
	// what it has, it fetches /device/policy.
	resp := map[string]any{"server_time": now.UnixMilli(), "policy_version": ver}
	if update {
		resp["update"] = true
	}
	if pin != "" {
		resp["new_pin"] = pin
	}
	if len(uninstall) > 0 {
		resp["uninstall"] = uninstall
	}
	writeJSON(w, http.StatusOK, resp)
}

// POST /api/v1/device/requests {minutes, reason} — "وقت بیشتر".
func (s *Server) handleDeviceRequest(w http.ResponseWriter, r *http.Request, d model.Device) {
	var in struct {
		Minutes int    `json:"minutes"`
		Reason  string `json:"reason"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	if in.Minutes < 5 || in.Minutes > 240 {
		writeErr(w, http.StatusBadRequest, "minutes must be 5..240")
		return
	}
	var q model.TimeRequest
	var familyID string
	err := s.st.Update(func(st *model.State) error {
		c := st.Children[d.ChildID]
		if c == nil {
			return errNotFound
		}
		familyID = c.FamilyID
		for _, x := range st.Requests {
			if x.ChildID == c.ID && x.Status == model.ReqPending {
				return invalid("a request is already pending")
			}
		}
		if s.deniedToday(st, c) {
			return invalid("requests are closed for today")
		}
		q = model.TimeRequest{
			ID: newID("req"), ChildID: c.ID, DeviceID: d.ID, Minutes: in.Minutes,
			Reason: truncate(strings.TrimSpace(in.Reason), 200), Status: model.ReqPending, Created: s.cfg.Now(),
		}
		st.Requests[q.ID] = &q
		pruneRequests(st)
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.hub.PublishFamily(familyID, Event{Type: "request", ChildID: d.ChildID})
	writeJSON(w, http.StatusCreated, q)
}

var deviceAlertTypes = map[string]bool{
	"permission_revoked": true, "admin_disable_attempt": true, "uninstall_attempt": true,
	"clock_changed": true, "vpn_app_detected": true, "safe_mode": true,
	"app_installed": true, "second_space_detected": true, "tamper": true,
}

// POST /api/v1/device/alerts {type, detail}
func (s *Server) handleDeviceAlert(w http.ResponseWriter, r *http.Request, d model.Device) {
	var in struct {
		Type   string `json:"type"`
		Detail string `json:"detail"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	if !deviceAlertTypes[in.Type] {
		writeErr(w, http.StatusBadRequest, "unknown alert type")
		return
	}
	var familyID string
	err := s.st.Update(func(st *model.State) error {
		c := st.Children[d.ChildID]
		if c == nil {
			return errNotFound
		}
		familyID = c.FamilyID
		addAlert(st, s.cfg.Now(), c.ID, d.ID, in.Type, truncate(in.Detail, 300))
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.hub.PublishFamily(familyID, Event{Type: "alert", ChildID: d.ChildID})
	w.WriteHeader(http.StatusNoContent)
}

// PUT /api/v1/device/apps {apps:[{package,label,system}]} — full list of
// launchable apps, sent after pairing and whenever an app is (un)installed.
func (s *Server) handleDeviceApps(w http.ResponseWriter, r *http.Request, d model.Device) {
	var in struct {
		Apps []model.InstalledApp `json:"apps"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	if len(in.Apps) > 1000 {
		writeErr(w, http.StatusBadRequest, "too many apps")
		return
	}
	apps := make([]model.InstalledApp, 0, len(in.Apps))
	seen := map[string]bool{}
	for _, a := range in.Apps {
		if !pkgRe.MatchString(a.Package) || seen[a.Package] {
			continue
		}
		seen[a.Package] = true
		apps = append(apps, model.InstalledApp{Package: a.Package, Label: truncate(strings.TrimSpace(a.Label), 60), System: a.System})
	}
	var familyID string
	err := s.st.Update(func(st *model.State) error {
		c := st.Children[d.ChildID]
		if c == nil {
			return errNotFound
		}
		familyID = c.FamilyID
		c.Installed = apps
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.hub.PublishFamily(familyID, Event{Type: "status", ChildID: d.ChildID})
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleDeviceEvents(w http.ResponseWriter, r *http.Request, d model.Device) {
	var ver int64
	s.st.View(func(st *model.State) error {
		if c := st.Children[d.ChildID]; c != nil {
			ver = c.PolicyVer
		}
		return nil
	})
	ch := s.hub.sub(s.hub.devices, d.ID)
	defer s.hub.unsub(s.hub.devices, d.ID, ch)
	// The hello event carries the current version so a reconnecting phone
	// immediately knows whether it missed a change.
	stream(w, r, ch, Event{Type: "policy", Version: ver})
}

func pruneRequests(st *model.State) {
	cut := time.Now().AddDate(0, 0, -30)
	for id, q := range st.Requests {
		if q.Status != model.ReqPending && q.Created.Before(cut) {
			delete(st.Requests, id)
		}
	}
}

func cleanLabels(in map[string]string) map[string]string {
	out := map[string]string{}
	for k, v := range in {
		if v = strings.TrimSpace(v); pkgRe.MatchString(k) && v != "" {
			out[k] = truncate(v, 60)
		}
	}
	return out
}

func truncate(s string, n int) string {
	if utf8.RuneCountInString(s) <= n {
		return s
	}
	return string([]rune(s)[:n])
}

func clamp(v, lo, hi int) int { return max(lo, min(hi, v)) }

func abs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}
