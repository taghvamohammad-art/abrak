package api

import (
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

func (s *Server) loc(st *model.State, familyID string) *time.Location {
	tz := s.cfg.DefaultTimezone
	if f := st.Families[familyID]; f != nil && f.Timezone != "" {
		tz = f.Timezone
	}
	l, err := time.LoadLocation(tz)
	if err != nil {
		return time.UTC
	}
	return l
}

func (s *Server) today(st *model.State, familyID string) string {
	return s.cfg.Now().In(s.loc(st, familyID)).Format("2006-01-02")
}

// Policy is what the child app enforces. It is complete: the device needs
// nothing else to enforce rules offline.
type Policy struct {
	Version       int64       `json:"version"`
	ChildName     string      `json:"child_name"`
	BirthYear     int         `json:"birth_year,omitempty"` // lets the phone pick the kid or teen theme
	Kind          string      `json:"kind,omitempty"`       // "tv" for a shared TV
	Timezone      string      `json:"timezone"`
	Date          string      `json:"date"`            // the date TodayExtraMin applies to
	TodayExtraMin int         `json:"today_extra_min"` // added to daily limit on Date only
	Rules         model.Rules `json:"rules"`
	ServerTime    int64       `json:"server_time"` // unix ms, for clock-tamper detection
	// The parent said no to a time request today: no more asking until tomorrow.
	RequestsClosed bool `json:"requests_closed,omitempty"`
	// The family's parents, for the child's "call" buttons.
	Parents []PolicyParent `json:"parents"`
	// "Parents watching" window (unix ms): no limits, time not counted.
	FreeFrom  int64 `json:"free_from,omitempty"`
	FreeUntil int64 `json:"free_until,omitempty"`
}

type PolicyParent struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

func (s *Server) buildPolicy(st *model.State, c *model.Child) Policy {
	f := st.Families[c.FamilyID]
	tz := s.cfg.DefaultTimezone
	if f != nil && f.Timezone != "" {
		tz = f.Timezone
	}
	day := s.today(st, c.FamilyID)
	return Policy{
		Version:        c.PolicyVer,
		ChildName:      c.Name,
		BirthYear:      c.BirthYear,
		Kind:           c.Kind,
		Timezone:       tz,
		Date:           day,
		TodayExtraMin:  c.Adjust[day],
		Rules:          c.Rules,
		ServerTime:     s.cfg.Now().UnixMilli(),
		RequestsClosed: s.deniedToday(st, c),
		Parents:        policyParents(st, c.FamilyID),
		FreeFrom:       c.FreeFrom,
		FreeUntil:      c.FreeUntil,
	}
}

func policyParents(st *model.State, familyID string) []PolicyParent {
	out := []PolicyParent{}
	for _, p := range st.Parents {
		if p.FamilyID == familyID {
			out = append(out, PolicyParent{ID: p.ID, Name: p.Name})
		}
	}
	sort.Slice(out, func(i, j int) bool {
		return out[i].Name < out[j].Name || (out[i].Name == out[j].Name && out[i].ID < out[j].ID)
	})
	return out
}

// deniedToday: a time request of this child was turned down today (family time).
func (s *Server) deniedToday(st *model.State, c *model.Child) bool {
	loc := s.loc(st, c.FamilyID)
	day := s.today(st, c.FamilyID)
	for _, q := range st.Requests {
		if q.ChildID == c.ID && q.Status == model.ReqDenied && q.Created.In(loc).Format("2006-01-02") == day {
			return true
		}
	}
	return false
}

// ChildSummary is what the parent dashboard shows per child.
type ChildSummary struct {
	ID            string          `json:"id"`
	Name          string          `json:"name"`
	BirthYear     int             `json:"birth_year,omitempty"`
	Kind          string          `json:"kind,omitempty"`
	LimitMin      int             `json:"limit_min"` // daily limit + today's adjustment
	UsedMin       int             `json:"used_min"`
	RemainingMin  int             `json:"remaining_min"`
	Locked        bool            `json:"locked"`
	InternetOff   bool            `json:"internet_blocked"`
	FullLock      bool            `json:"full_lock"`
	PolicyVersion int64           `json:"policy_version"`
	Devices       []DeviceSummary `json:"devices"`
	// Messages from the child the parents haven't opened yet.
	UnreadMessages int `json:"unread_messages"`
	// Parents watching until this time (unix ms); 0 when not.
	FreeUntil int64 `json:"free_until,omitempty"`
}

// ParentInfo is a parent of the family as listed in the dashboard.
type ParentInfo struct {
	ID      string    `json:"id"`
	Name    string    `json:"name"`
	Created time.Time `json:"created"`
	owner   bool
}

type DeviceSummary struct {
	ID          string            `json:"id"`
	Model       string            `json:"model"`
	Mode        string            `json:"mode"`
	Online      bool              `json:"online"`
	LastSeen    time.Time         `json:"last_seen"`
	Applied     bool              `json:"policy_applied"`
	Foreground  string            `json:"foreground,omitempty"`
	Battery     int               `json:"battery"`
	Permissions bool              `json:"permissions_ok"`
	AppVersion  int               `json:"app_version"`
	Labels      map[string]string `json:"labels,omitempty"`
	Location    *model.Location   `json:"location,omitempty"`
}

func (s *Server) summarize(st *model.State, c *model.Child) ChildSummary {
	day := s.today(st, c.FamilyID)
	limit := c.Rules.DailyLimitMin + c.Adjust[day]
	if limit < 0 {
		limit = 0
	}
	used := 0
	if u, ok := c.History[day]; ok {
		used = u.UsedMin
	}
	sum := ChildSummary{
		ID: c.ID, Name: c.Name, BirthYear: c.BirthYear, Kind: c.Kind,
		LimitMin: limit, UsedMin: used, RemainingMin: max(0, limit-used),
		Locked: c.Rules.Locked, InternetOff: c.Rules.InternetBlocked, FullLock: c.Rules.FullLock,
		PolicyVersion: c.PolicyVer, Devices: []DeviceSummary{},
	}
	if c.FreeUntil > s.cfg.Now().UnixMilli() {
		sum.FreeUntil = c.FreeUntil
	}
	for _, m := range st.Messages {
		if m.ChildID == c.ID && m.From == "child" && !m.Read {
			sum.UnreadMessages++
		}
	}
	for _, d := range st.Devices {
		if d.ChildID != c.ID {
			continue
		}
		sum.Devices = append(sum.Devices, DeviceSummary{
			ID: d.ID, Model: d.Model, Mode: d.Mode,
			Online:      s.hub.DeviceOnline(d.ID) || s.cfg.Now().Sub(d.LastSeen) < 3*time.Minute,
			LastSeen:    d.LastSeen,
			Applied:     d.AppliedVer >= c.PolicyVer,
			Foreground:  d.Status.Foreground,
			Battery:     d.Status.Battery,
			Permissions: d.Status.PermissionsOK,
			AppVersion:  d.Status.AppVersion,
			Labels:      d.Status.Labels,
			Location:    d.Location,
		})
	}
	sort.Slice(sum.Devices, func(i, j int) bool { return sum.Devices[i].ID < sum.Devices[j].ID })
	return sum
}

var hhmm = regexp.MustCompile(`^([01][0-9]|2[0-3]):[0-5][0-9]$`)
var phoneRe = regexp.MustCompile(`^\+?[0-9]{3,15}$`)
var pkgRe = regexp.MustCompile(`^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$`)

func validateRules(r *model.Rules) error {
	if r.DailyLimitMin < 0 || r.DailyLimitMin > 24*60 {
		return invalid("daily_limit_min must be 0..1440")
	}
	if len(r.Schedules) > 20 {
		return invalid("too many schedules")
	}
	for i, sc := range r.Schedules {
		if !hhmm.MatchString(sc.Start) || !hhmm.MatchString(sc.End) {
			return invalid("schedule %d: start/end must be HH:MM", i)
		}
		if sc.Kind == "" {
			r.Schedules[i].Kind = "custom"
		}
		for _, d := range sc.Days {
			if d < 0 || d > 6 {
				return invalid("schedule %d: days must be 0..6", i)
			}
		}
	}
	if len(r.Contacts) > 5 {
		return invalid("at most 5 contacts")
	}
	for i, ct := range r.Contacts {
		r.Contacts[i].Name = truncate(strings.TrimSpace(ct.Name), 30)
		if !phoneRe.MatchString(ct.Phone) {
			return invalid("contact %d: phone must be digits, optionally starting with +", i)
		}
	}
	if len(r.Apps) > 1000 {
		return invalid("too many app rules")
	}
	seen := map[string]bool{}
	for i, a := range r.Apps {
		if !pkgRe.MatchString(a.Package) {
			return invalid("app %d: invalid package name %q", i, a.Package)
		}
		if seen[a.Package] {
			return invalid("app %q listed twice", a.Package)
		}
		seen[a.Package] = true
		switch a.Mode {
		case model.AppAllow, model.AppBlock, model.AppAlways:
		case model.AppLimit:
			if a.LimitMin < 0 || a.LimitMin > 24*60 {
				return invalid("app %q: limit_min must be 0..1440", a.Package)
			}
		default:
			return invalid("app %q: mode must be allow|limit|block|always", a.Package)
		}
	}
	return nil
}

// pruneHistory keeps the last 90 days of usage and adjustments.
func pruneHistory(c *model.Child, today string) {
	t, err := time.Parse("2006-01-02", today)
	if err != nil {
		return
	}
	cut := t.AddDate(0, 0, -90).Format("2006-01-02")
	for d := range c.History {
		if d < cut {
			delete(c.History, d)
		}
	}
	for d := range c.Adjust {
		if d < cut {
			delete(c.Adjust, d)
		}
	}
}

// sleeping reports whether a "sleep" schedule covers local time t. Same rule
// as the phone (PolicyEngine.inWindow): a window crossing midnight belongs to
// the day it starts on; days use Go's weekday numbering (0 = Sunday).
func sleeping(schedules []model.Schedule, t time.Time) bool {
	minute := func(hhmm string) (int, bool) {
		if len(hhmm) != 5 || hhmm[2] != ':' {
			return 0, false
		}
		h, err1 := strconv.Atoi(hhmm[:2])
		m, err2 := strconv.Atoi(hhmm[3:])
		if err1 != nil || err2 != nil {
			return 0, false
		}
		return h*60 + m, true
	}
	appliesOn := func(sc model.Schedule, wd time.Weekday) bool {
		if len(sc.Days) == 0 {
			return true
		}
		for _, d := range sc.Days {
			if d == int(wd) {
				return true
			}
		}
		return false
	}
	now := t.Hour()*60 + t.Minute()
	today := t.Weekday()
	yesterday := t.AddDate(0, 0, -1).Weekday()
	for _, sc := range schedules {
		if sc.Kind != "sleep" {
			continue
		}
		start, ok1 := minute(sc.Start)
		end, ok2 := minute(sc.End)
		if !ok1 || !ok2 || start == end {
			continue
		}
		if start < end {
			if appliesOn(sc, today) && now >= start && now < end {
				return true
			}
		} else if (appliesOn(sc, today) && now >= start) || (appliesOn(sc, yesterday) && now < end) {
			return true
		}
	}
	return false
}
