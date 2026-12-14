package api

import (
	"crypto/subtle"
	"net/http"
	"regexp"
	"slices"
	"sort"
	"strings"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

func (s *Server) handleTime(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]int64{"server_time": s.cfg.Now().UnixMilli()})
}

// POST /api/v1/parent/register {setup_code, name, family_name?}
// The first parent uses the setup code printed in the server log (single
// use). Every later parent (the other parent, a new phone) uses an invite
// code from a parent already in the family, in the same field.
func (s *Server) handleParentRegister(w http.ResponseWriter, r *http.Request) {
	if !s.limiter.allow("setup:"+clientIP(r), s.cfg.Now()) {
		writeErr(w, http.StatusTooManyRequests, "too many attempts, try later")
		return
	}
	var in struct {
		SetupCode  string `json:"setup_code"`
		Name       string `json:"name"`
		FamilyName string `json:"family_name"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	in.Name = strings.TrimSpace(in.Name)
	if in.Name == "" {
		writeErr(w, http.StatusBadRequest, "name required")
		return
	}
	tok := newToken()
	var p model.Parent
	code := strings.TrimSpace(in.SetupCode)
	err := s.st.Update(func(st *model.State) error {
		now := s.cfg.Now()
		if inv := st.Invites[code]; inv != nil && code != "" {
			delete(st.Invites, code)
			if now.After(inv.Expires) || (!inv.NewFamily && st.Families[inv.FamilyID] == nil) {
				return invalid("invalid setup code")
			}
			famID := inv.FamilyID
			if inv.NewFamily {
				fam := &model.Family{ID: newID("fam"), Name: strings.TrimSpace(in.FamilyName), Timezone: s.cfg.DefaultTimezone, Created: now}
				if fam.Name == "" {
					fam.Name = "خانواده"
				}
				st.Families[fam.ID] = fam
				famID = fam.ID
			}
			p = model.Parent{ID: newID("par"), FamilyID: famID, Name: in.Name, TokenHash: hashToken(tok), Created: now}
			st.Parents[p.ID] = &p
			if inv.NewFamily {
				st.Families[famID].AdminID = p.ID
			}
			return nil
		}
		if st.SetupCode == "" || subtle.ConstantTimeCompare([]byte(st.SetupCode), []byte(code)) != 1 {
			return invalid("invalid setup code")
		}
		fam := &model.Family{ID: newID("fam"), Name: in.FamilyName, Timezone: s.cfg.DefaultTimezone, Created: now}
		if fam.Name == "" {
			fam.Name = "خانواده"
		}
		st.Families[fam.ID] = fam
		p = model.Parent{ID: newID("par"), FamilyID: fam.ID, Name: in.Name, TokenHash: hashToken(tok), Created: now, Owner: true}
		st.Parents[p.ID] = &p
		fam.AdminID = p.ID
		st.SetupCode = ""
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"token": tok, "parent_id": p.ID, "family_id": p.FamilyID})
}

// POST /api/v1/family/invite {new_family?} — 8-digit code, 24 hours, single
// use, entered in کودک‌بان's setup screen like the setup code.
// Default: another parent joins this family (a new code replaces the old one).
// new_family (server owner only): starts a separate family on this server.
func (s *Server) handleCreateInvite(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var in struct {
		NewFamily bool `json:"new_family"`
	}
	if r.ContentLength != 0 {
		if err := readJSON(r, &in); err != nil {
			writeStoreErr(w, err)
			return
		}
	}
	if in.NewFamily && !p.Owner {
		writeErr(w, http.StatusForbidden, "only the server owner can create new families")
		return
	}
	var inv model.Invite
	err := s.st.Update(func(st *model.State) error {
		now := s.cfg.Now()
		for code, x := range st.Invites {
			if now.After(x.Expires) || (x.FamilyID == p.FamilyID && x.NewFamily == in.NewFamily && x.By == p.ID) {
				delete(st.Invites, code)
			}
		}
		for {
			code := randomDigits(8)
			if st.Invites[code] == nil && code != st.SetupCode {
				inv = model.Invite{Code: code, FamilyID: p.FamilyID, By: p.ID, Expires: now.Add(24 * time.Hour), NewFamily: in.NewFamily}
				st.Invites[code] = &inv
				return nil
			}
		}
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"code": inv.Code, "expires": inv.Expires})
}

// DELETE /api/v1/parents/{id} — remove another parent of the family (a lost
// or replaced phone). That phone gets 401 and returns to the setup screen.
func (s *Server) handleDeleteParent(w http.ResponseWriter, r *http.Request, p model.Parent) {
	id := r.PathValue("id")
	err := s.st.Update(func(st *model.State) error {
		x := st.Parents[id]
		if x == nil || x.FamilyID != p.FamilyID {
			return errNotFound
		}
		if x.ID == p.ID {
			return invalid("you can't remove yourself")
		}
		if familyAdmin(st, p.FamilyID) != p.ID {
			return errForbidden
		}
		delete(st.Parents, id)
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// PATCH /api/v1/parent/me {name} — a parent renames themself. The children's
// phones get a new policy so their call buttons show the new name.
func (s *Server) handleRenameMe(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var in struct {
		Name string `json:"name"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	name := truncate(strings.TrimSpace(in.Name), 40)
	if name == "" {
		writeErr(w, http.StatusBadRequest, "name required")
		return
	}
	type push struct {
		device string
		ver    int64
	}
	var pushes []push
	err := s.st.Update(func(st *model.State) error {
		me := st.Parents[p.ID]
		if me == nil {
			return errNotFound
		}
		me.Name = name
		for _, c := range st.Children {
			if c.FamilyID != p.FamilyID {
				continue
			}
			c.PolicyVer++
			for _, d := range st.Devices {
				if d.ChildID == c.ID {
					pushes = append(pushes, push{d.ID, c.PolicyVer})
				}
			}
		}
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	for _, x := range pushes {
		s.hub.PublishDevice(x.device, Event{Type: "policy", Version: x.ver})
	}
	s.hub.PublishFamily(p.FamilyID, Event{Type: "status"})
	writeJSON(w, http.StatusOK, map[string]string{"name": name})
}

// familyAdmin: the parent who started the family (the earliest one); they
// invited the others and alone may remove a parent or a child's phone.
func familyAdmin(st *model.State, familyID string) string {
	if f := st.Families[familyID]; f != nil && f.AdminID != "" && st.Parents[f.AdminID] != nil {
		return f.AdminID
	}
	var first *model.Parent
	for _, x := range st.Parents {
		if x.FamilyID != familyID {
			continue
		}
		if x.Owner { // the server's owner started their family
			return x.ID
		}
		if first == nil || x.Created.Before(first.Created) || (x.Created.Equal(first.Created) && x.ID < first.ID) {
			first = x
		}
	}
	if first == nil {
		return ""
	}
	return first.ID
}

func (s *Server) childOf(st *model.State, p model.Parent, id string) (*model.Child, error) {
	c := st.Children[id]
	if c == nil || c.FamilyID != p.FamilyID {
		return nil, errNotFound
	}
	return c, nil
}

// GET /api/v1/family — everything the dashboard needs in one call.
func (s *Server) handleFamily(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var out struct {
		Family   *model.Family        `json:"family"`
		Children []ChildSummary       `json:"children"`
		Requests []*model.TimeRequest `json:"pending_requests"`
		Alerts   int                  `json:"unacked_alerts"`
		Parents  []ParentInfo         `json:"parents"`
		Me       string               `json:"me"`
		Owner    bool                 `json:"owner"`
		// Admin is the family's first parent: the only one who may remove
		// other parents or disconnect a child's phone.
		Admin string `json:"admin"`
		// Unread messages from the other parents in the parents' chat.
		ParentsUnread int `json:"parents_unread"`
	}
	out.Me, out.Owner = p.ID, p.Owner
	s.st.View(func(st *model.State) error {
		out.Admin = familyAdmin(st, p.FamilyID)
		out.ParentsUnread = parentsUnread(st, p)
		f := *st.Families[p.FamilyID]
		out.Family = &f
		out.Children = []ChildSummary{}
		out.Requests = []*model.TimeRequest{}
		out.Parents = []ParentInfo{}
		for _, x := range st.Parents {
			if x.FamilyID == p.FamilyID {
				out.Parents = append(out.Parents, ParentInfo{ID: x.ID, Name: x.Name, Created: x.Created, owner: x.Owner})
			}
		}
		for _, c := range st.Children {
			if c.FamilyID == p.FamilyID {
				out.Children = append(out.Children, s.summarize(st, c))
			}
		}
		for _, q := range st.Requests {
			if q.Status == model.ReqPending && st.Children[q.ChildID] != nil && st.Children[q.ChildID].FamilyID == p.FamilyID {
				cp := *q
				out.Requests = append(out.Requests, &cp)
			}
		}
		for _, a := range st.Alerts {
			if !a.Acked && st.Children[a.ChildID] != nil && st.Children[a.ChildID].FamilyID == p.FamilyID {
				out.Alerts++
			}
		}
		return nil
	})
	sort.Slice(out.Children, func(i, j int) bool { return out.Children[i].Name < out.Children[j].Name })
	// The server owner first, then by joining time (ID breaks ties within one instant).
	sort.Slice(out.Parents, func(i, j int) bool {
		a, b := out.Parents[i], out.Parents[j]
		if a.owner != b.owner {
			return a.owner
		}
		if !a.Created.Equal(b.Created) {
			return a.Created.Before(b.Created)
		}
		return a.ID < b.ID
	})
	sort.Slice(out.Requests, func(i, j int) bool { return out.Requests[i].Created.Before(out.Requests[j].Created) })
	writeJSON(w, http.StatusOK, out)
}

// POST /api/v1/children {name, birth_year?, daily_limit_min?}
func (s *Server) handleCreateChild(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var in struct {
		Name          string `json:"name"`
		BirthYear     int    `json:"birth_year"`
		Kind          string `json:"kind"`
		DailyLimitMin *int   `json:"daily_limit_min"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	in.Name = strings.TrimSpace(in.Name)
	if in.Name == "" {
		writeErr(w, http.StatusBadRequest, "name required")
		return
	}
	if in.Kind != "" && in.Kind != model.KindTV {
		writeErr(w, http.StatusBadRequest, "kind must be empty or tv")
		return
	}
	c := &model.Child{
		ID: newID("chd"), FamilyID: p.FamilyID, Name: in.Name, BirthYear: in.BirthYear, Kind: in.Kind,
		Rules: model.DefaultRules(), PolicyVer: 1,
		Adjust: map[string]int{}, History: map[string]model.DayUsage{}, Created: s.cfg.Now(),
	}
	if c.Kind == model.KindTV {
		c.Rules = model.DefaultTVRules()
	}
	if in.DailyLimitMin != nil {
		c.Rules.DailyLimitMin = *in.DailyLimitMin
	}
	if err := validateRules(&c.Rules); err != nil {
		writeStoreErr(w, err)
		return
	}
	var sum ChildSummary
	err := s.st.Update(func(st *model.State) error {
		st.Children[c.ID] = c
		sum = s.summarize(st, c)
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, http.StatusCreated, sum)
}

// GET /api/v1/children/{id} — summary plus full rules.
func (s *Server) handleGetChild(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var out struct {
		ChildSummary
		Rules     model.Rules          `json:"rules"`
		Installed []model.InstalledApp `json:"installed"`
		TodayApps map[string]int       `json:"today_apps"`
	}
	err := s.st.View(func(st *model.State) error {
		c, err := s.childOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		out.ChildSummary = s.summarize(st, c)
		out.Rules = c.Rules
		out.Installed = append([]model.InstalledApp{}, c.Installed...)
		out.TodayApps = map[string]int{}
		for k, v := range c.History[s.today(st, c.FamilyID)].Apps {
			out.TodayApps[k] = v
		}
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, out)
}

// PATCH /api/v1/children/{id} {name?, birth_year?}
func (s *Server) handleUpdateChild(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var in struct {
		Name      *string `json:"name"`
		BirthYear *int    `json:"birth_year"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	s.mutateChild(w, r, p, func(st *model.State, c *model.Child) error {
		if in.Name != nil {
			n := strings.TrimSpace(*in.Name)
			if n == "" {
				return invalid("name required")
			}
			c.Name = n
		}
		if in.BirthYear != nil {
			c.BirthYear = *in.BirthYear
		}
		return nil
	})
}

// mutateChild applies fn, bumps the policy version, saves, pushes the change
// to the child's devices and answers with the new summary.
func (s *Server) mutateChild(w http.ResponseWriter, r *http.Request, p model.Parent, fn func(st *model.State, c *model.Child) error) {
	var sum ChildSummary
	var devices []string
	err := s.st.Update(func(st *model.State) error {
		c, err := s.childOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		if err := fn(st, c); err != nil {
			return err
		}
		c.PolicyVer++
		pruneHistory(c, s.today(st, c.FamilyID))
		for _, d := range st.Devices {
			if d.ChildID == c.ID {
				devices = append(devices, d.ID)
			}
		}
		sum = s.summarize(st, c)
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	for _, d := range devices {
		s.hub.PublishDevice(d, Event{Type: "policy", Version: sum.PolicyVersion})
	}
	s.hub.PublishFamily(p.FamilyID, Event{Type: "status", ChildID: sum.ID})
	writeJSON(w, http.StatusOK, sum)
}

// PUT /api/v1/children/{id}/rules — full replacement of Rules.
func (s *Server) handlePutRules(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var rules model.Rules
	if err := readJSON(r, &rules); err != nil {
		writeStoreErr(w, err)
		return
	}
	if err := validateRules(&rules); err != nil {
		writeStoreErr(w, err)
		return
	}
	s.mutateChild(w, r, p, func(st *model.State, c *model.Child) error {
		c.Rules = rules
		return nil
	})
}

// POST /api/v1/children/{id}/adjust {minutes} — add (or remove, if negative)
// minutes for TODAY only. The result never goes below zero total.
func (s *Server) handleAdjust(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var in struct {
		Minutes int `json:"minutes"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	if in.Minutes == 0 || in.Minutes < -24*60 || in.Minutes > 24*60 {
		writeErr(w, http.StatusBadRequest, "minutes must be non-zero, -1440..1440")
		return
	}
	s.mutateChild(w, r, p, func(st *model.State, c *model.Child) error {
		applyAdjust(c, s.today(st, c.FamilyID), in.Minutes)
		return nil
	})
}

// POST /api/v1/children/{id}/free {minutes}: "parents watching" — the
// limits are off for that long and the time isn't the child's. 0 ends it.
func (s *Server) handleFree(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var in struct {
		Minutes int `json:"minutes"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	if in.Minutes < 0 || in.Minutes > 12*60 {
		writeErr(w, http.StatusBadRequest, "minutes must be 0..720")
		return
	}
	now := s.cfg.Now().UnixMilli()
	s.mutateChild(w, r, p, func(st *model.State, c *model.Child) error {
		applyFree(c, now, in.Minutes)
		return nil
	})
}

func applyFree(c *model.Child, now int64, minutes int) {
	active := c.FreeUntil > now
	if minutes == 0 {
		if active {
			c.FreeUntil = now
		}
		return
	}
	if !active {
		c.FreeFrom = now
	}
	c.FreeUntil = now + int64(minutes)*60_000
}

func applyAdjust(c *model.Child, day string, minutes int) {
	if c.Adjust == nil {
		c.Adjust = map[string]int{}
	}
	v := c.Adjust[day] + minutes
	// Don't let the effective limit go below 0 (or above a day).
	if c.Rules.DailyLimitMin+v < 0 {
		v = -c.Rules.DailyLimitMin
	}
	if c.Rules.DailyLimitMin+v > 24*60 {
		v = 24*60 - c.Rules.DailyLimitMin
	}
	c.Adjust[day] = v
}

// POST /api/v1/children/{id}/lock {on} and .../internet {blocked}
func (s *Server) handleToggle(which string) func(w http.ResponseWriter, r *http.Request, p model.Parent) {
	return func(w http.ResponseWriter, r *http.Request, p model.Parent) {
		var in struct {
			On      *bool `json:"on"`
			Blocked *bool `json:"blocked"`
		}
		if err := readJSON(r, &in); err != nil {
			writeStoreErr(w, err)
			return
		}
		v := in.On
		if which == "internet" {
			v = in.Blocked
		}
		if v == nil {
			writeErr(w, http.StatusBadRequest, "missing boolean")
			return
		}
		s.mutateChild(w, r, p, func(st *model.State, c *model.Child) error {
			switch which {
			case "locked":
				c.Rules.Locked = *v
			case "full_lock":
				c.Rules.FullLock = *v
			default:
				c.Rules.InternetBlocked = *v
			}
			return nil
		})
	}
}

// POST /api/v1/children/{id}/pairing — 6-digit code valid 10 minutes.
func (s *Server) handleCreatePairing(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var pr model.Pairing
	err := s.st.Update(func(st *model.State) error {
		c, err := s.childOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		for code, x := range st.Pairings {
			if x.ChildID == c.ID {
				delete(st.Pairings, code)
			}
		}
		for {
			code := randomDigits(6)
			if st.Pairings[code] == nil {
				pr = model.Pairing{Code: code, ChildID: c.ID, Expires: s.cfg.Now().Add(10 * time.Minute)}
				st.Pairings[code] = &pr
				return nil
			}
		}
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"code": pr.Code, "expires": pr.Expires})
}

// GET /api/v1/children/{id}/usage?days=7
func (s *Server) handleUsage(w http.ResponseWriter, r *http.Request, p model.Parent) {
	type day struct {
		Date string `json:"date"`
		model.DayUsage
		LimitMin int `json:"limit_min"`
	}
	out := []day{}
	err := s.st.View(func(st *model.State) error {
		c, err := s.childOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		for d, u := range c.History {
			out = append(out, day{Date: d, DayUsage: u, LimitMin: c.Rules.DailyLimitMin + c.Adjust[d]})
		}
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Date > out[j].Date })
	writeJSON(w, http.StatusOK, out)
}

// DELETE /api/v1/devices/{id} — unpair. The phone gets 401 on its next call
// and returns to the pairing screen (only after the parent PIN in full mode).
func (s *Server) handleDeleteDevice(w http.ResponseWriter, r *http.Request, p model.Parent) {
	err := s.st.Update(func(st *model.State) error {
		d := st.Devices[r.PathValue("id")]
		if d == nil {
			return errNotFound
		}
		if _, err := s.childOf(st, p, d.ChildID); err != nil {
			return err
		}
		if familyAdmin(st, p.FamilyID) != p.ID {
			return errForbidden
		}
		delete(st.Devices, d.ID)
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.hub.PublishDevice(r.PathValue("id"), Event{Type: "unpaired"})
	w.WriteHeader(http.StatusNoContent)
}

// POST /api/v1/devices/{id}/update — ask the phone to update ابرک now: at
// once over its event stream when connected, otherwise with its next heartbeat.
func (s *Server) handleUpdateDevice(w http.ResponseWriter, r *http.Request, p model.Parent) {
	id := r.PathValue("id")
	err := s.st.Update(func(st *model.State) error {
		d := st.Devices[id]
		if d == nil {
			return errNotFound
		}
		if _, err := s.childOf(st, p, d.ChildID); err != nil {
			return err
		}
		d.UpdateWanted = true
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	online := s.hub.DeviceOnline(id)
	s.hub.PublishDevice(id, Event{Type: "update"})
	writeJSON(w, http.StatusAccepted, map[string]any{"online": online})
}

// POST /api/v1/devices/{id}/pin {pin} — a new parent-mode PIN for the phone
// (or TV), for when it was forgotten. Kept on the server only until the
// phone's next heartbeat collects it; the event makes that happen at once.
func (s *Server) handleSetDevicePin(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var in struct {
		Pin string `json:"pin"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	if !pinRe.MatchString(in.Pin) {
		writeErr(w, http.StatusBadRequest, "pin must be 4..8 digits")
		return
	}
	id := r.PathValue("id")
	err := s.st.Update(func(st *model.State) error {
		d := st.Devices[id]
		if d == nil {
			return errNotFound
		}
		if _, err := s.childOf(st, p, d.ChildID); err != nil {
			return err
		}
		d.PendingPin = in.Pin
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	online := s.hub.DeviceOnline(id)
	s.hub.PublishDevice(id, Event{Type: "pin"})
	writeJSON(w, http.StatusAccepted, map[string]any{"online": online})
}

var pinRe = regexp.MustCompile(`^[0-9]{4,8}$`)

// POST /api/v1/children/{id}/uninstall {pkg} — remove an app from the
// child's phones (ابرک does it as device owner). Queued per device until its
// next heartbeat; the event makes that happen at once.
func (s *Server) handleUninstallApp(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var in struct {
		Pkg string `json:"pkg"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	if !pkgRe.MatchString(in.Pkg) || in.Pkg == "ir.abrak.kid" {
		writeErr(w, http.StatusBadRequest, "bad package")
		return
	}
	var devices []string
	err := s.st.Update(func(st *model.State) error {
		c, err := s.childOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		for _, d := range st.Devices {
			if d.ChildID != c.ID {
				continue
			}
			if !slices.Contains(d.PendingUninstall, in.Pkg) {
				d.PendingUninstall = append(d.PendingUninstall, in.Pkg)
			}
			devices = append(devices, d.ID)
		}
		if len(devices) == 0 {
			return invalid("no phone connected")
		}
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	for _, d := range devices {
		s.hub.PublishDevice(d, Event{Type: "uninstall"})
	}
	w.WriteHeader(http.StatusAccepted)
}

// GET /api/v1/requests?status=pending|all
func (s *Server) handleListRequests(w http.ResponseWriter, r *http.Request, p model.Parent) {
	all := r.URL.Query().Get("status") == "all"
	out := []model.TimeRequest{}
	s.st.View(func(st *model.State) error {
		for _, q := range st.Requests {
			c := st.Children[q.ChildID]
			if c != nil && c.FamilyID == p.FamilyID && (all || q.Status == model.ReqPending) {
				out = append(out, *q)
			}
		}
		return nil
	})
	sort.Slice(out, func(i, j int) bool { return out[i].Created.After(out[j].Created) })
	writeJSON(w, http.StatusOK, out)
}

// POST /api/v1/requests/{id}/approve {minutes?} | /deny
func (s *Server) handleDecide(approve bool) func(w http.ResponseWriter, r *http.Request, p model.Parent) {
	return func(w http.ResponseWriter, r *http.Request, p model.Parent) {
		var in struct {
			Minutes int `json:"minutes"`
		}
		if approve && r.ContentLength != 0 {
			if err := readJSON(r, &in); err != nil {
				writeStoreErr(w, err)
				return
			}
		}
		var q model.TimeRequest
		var devices []string
		var ver int64
		err := s.st.Update(func(st *model.State) error {
			x := st.Requests[r.PathValue("id")]
			if x == nil {
				return errNotFound
			}
			c, err := s.childOf(st, p, x.ChildID)
			if err != nil {
				return err
			}
			if x.Status != model.ReqPending {
				return invalid("request already decided")
			}
			x.Decided = s.cfg.Now()
			if approve {
				m := x.Minutes
				if in.Minutes > 0 {
					m = min(in.Minutes, 24*60)
				}
				x.Status, x.Granted = model.ReqApproved, m
				applyAdjust(c, s.today(st, c.FamilyID), m)
			} else {
				x.Status = model.ReqDenied
			}
			// Bump the policy even on deny so the phone learns the outcome.
			c.PolicyVer++
			ver = c.PolicyVer
			for _, d := range st.Devices {
				if d.ChildID == c.ID {
					devices = append(devices, d.ID)
				}
			}
			q = *x
			return nil
		})
		if err != nil {
			writeStoreErr(w, err)
			return
		}
		for _, d := range devices {
			s.hub.PublishDevice(d, Event{Type: "policy", Version: ver})
		}
		s.hub.PublishFamily(p.FamilyID, Event{Type: "request", ChildID: q.ChildID})
		writeJSON(w, http.StatusOK, q)
	}
}

func (s *Server) handleListAlerts(w http.ResponseWriter, r *http.Request, p model.Parent) {
	out := []model.Alert{}
	s.st.View(func(st *model.State) error {
		for _, a := range st.Alerts {
			c := st.Children[a.ChildID]
			if c != nil && c.FamilyID == p.FamilyID {
				out = append(out, *a)
			}
		}
		return nil
	})
	sort.Slice(out, func(i, j int) bool { return out[i].Created.After(out[j].Created) })
	if len(out) > 100 {
		out = out[:100]
	}
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) handleAckAlert(w http.ResponseWriter, r *http.Request, p model.Parent) {
	err := s.st.Update(func(st *model.State) error {
		a := st.Alerts[r.PathValue("id")]
		if a == nil {
			return errNotFound
		}
		if _, err := s.childOf(st, p, a.ChildID); err != nil {
			return err
		}
		a.Acked = true
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleParentEvents(w http.ResponseWriter, r *http.Request, p model.Parent) {
	ch := s.hub.sub(s.hub.family, p.FamilyID)
	defer s.hub.unsub(s.hub.family, p.FamilyID, ch)
	// Events meant for one parent (a call) are dropped for the others.
	mine := make(chan Event, 64)
	go func() {
		for {
			select {
			case <-r.Context().Done():
				return
			case e := <-ch:
				if e.ForParent != "" && e.ForParent != p.ID {
					continue
				}
				select {
				case mine <- e:
				default:
				}
			}
		}
	}()
	stream(w, r, mine, Event{Type: "hello"})
}
