// Package model holds the persisted data types of the Abrak server.
package model

import "time"

// Rules is everything a parent configures for one child. The device receives
// it inside Policy and enforces it offline.
type Rules struct {
	DailyLimitMin   int        `json:"daily_limit_min"`
	Schedules       []Schedule `json:"schedules"`
	Apps            []AppRule  `json:"apps"`
	Locked          bool       `json:"locked"`
	InternetBlocked bool       `json:"internet_blocked"`
	ApproveNewApps  bool       `json:"approve_new_apps"`
	BlockVPNApps    bool       `json:"block_vpn_apps"`
	// FullLock pins the phone to ابرک alone (lock task mode): only chatting
	// with the parents and calling Contacts remain. Stronger than Locked,
	// which still allows the phone app and "always" apps.
	FullLock bool      `json:"full_lock"`
	Contacts []Contact `json:"contacts"`
}

// Contact is a number the child may call even under FullLock.
type Contact struct {
	Name  string `json:"name"`
	Phone string `json:"phone"`
}

// Schedule is a recurring window (e.g. sleep 22:00-07:00). End before Start
// means the window crosses midnight. Days uses Go's weekday numbering
// (0 = Sunday ... 6 = Saturday); empty means every day.
type Schedule struct {
	Name  string `json:"name"`
	Kind  string `json:"kind"` // sleep | school | custom
	Days  []int  `json:"days"`
	Start string `json:"start"` // HH:MM
	End   string `json:"end"`   // HH:MM
}

// AppRule modes.
const (
	AppAllow  = "allow"  // counted against the daily limit
	AppLimit  = "limit"  // own per-app limit, also counted against the daily limit
	AppBlock  = "block"  // never opens
	AppAlways = "always" // always opens, never counted (phone, school apps)
)

type AppRule struct {
	Package  string `json:"package"`
	Label    string `json:"label,omitempty"`
	Mode     string `json:"mode"`
	LimitMin int    `json:"limit_min,omitempty"`
}

// InstalledApp is reported by the child phone so the parent can pick rules
// from a real list instead of typing package names.
type InstalledApp struct {
	Package string `json:"package"`
	Label   string `json:"label"`
	System  bool   `json:"system,omitempty"`
}

type Family struct {
	ID       string    `json:"id"`
	Name     string    `json:"name"`
	Timezone string    `json:"timezone"`
	Created  time.Time `json:"created"`
	// AdminID: the parent who started the family. Older families have none;
	// their earliest parent counts instead.
	AdminID string `json:"admin_id,omitempty"`
}

type Parent struct {
	ID        string    `json:"id"`
	FamilyID  string    `json:"family_id"`
	Name      string    `json:"name"`
	TokenHash string    `json:"token_hash"`
	Created   time.Time `json:"created"`
	// Owner is the server's owner (registered with the setup code). Only the
	// owner can create codes for new, separate families.
	Owner bool `json:"owner,omitempty"`
}

type DayUsage struct {
	UsedMin int            `json:"used_min"`
	Apps    map[string]int `json:"apps"`
}

const KindTV = "tv"

type Child struct {
	ID        string `json:"id"`
	FamilyID  string `json:"family_id"`
	Name      string `json:"name"`
	BirthYear int    `json:"birth_year,omitempty"`
	// Kind is "" for a child, KindTV for a shared TV: same rules, no chat.
	Kind      string              `json:"kind,omitempty"`
	Rules     Rules               `json:"rules"`
	PolicyVer int64               `json:"policy_version"`
	Adjust    map[string]int      `json:"adjust"`  // date (YYYY-MM-DD) -> extra minutes (may be negative)
	History   map[string]DayUsage `json:"history"` // date -> usage, pruned
	Installed []InstalledApp      `json:"installed"`
	Created   time.Time           `json:"created"`
	// "Parents watching": no limits from FreeFrom to FreeUntil (unix ms),
	// and that time isn't counted as the child's. For a shared TV.
	FreeFrom  int64 `json:"free_from,omitempty"`
	FreeUntil int64 `json:"free_until,omitempty"`
}

type DeviceStatus struct {
	Date          string         `json:"date"`
	UsedMin       int            `json:"used_min"`
	Apps          map[string]int `json:"apps"`
	Foreground    string         `json:"foreground,omitempty"`
	Battery       int            `json:"battery"`
	PermissionsOK bool           `json:"permissions_ok"`
	ClockSkewSec  int            `json:"clock_skew_sec"`
	AppVersion    int            `json:"app_version"`
	// Display names for the packages above (apps without a launcher icon,
	// like the home screen, aren't in the installed list).
	Labels map[string]string `json:"labels,omitempty"`
}

type Device struct {
	ID             string       `json:"id"`
	ChildID        string       `json:"child_id"`
	TokenHash      string       `json:"token_hash"`
	Model          string       `json:"model"`
	Android        int          `json:"android_sdk"`
	Mode           string       `json:"mode"` // full | light
	Created        time.Time    `json:"created"`
	LastSeen       time.Time    `json:"last_seen"`
	AppliedVer     int64        `json:"applied_version"`
	Status         DeviceStatus `json:"status"`
	OfflineAlerted bool         `json:"offline_alerted"`
	// A parent asked this phone to update ابرک; delivered with the next heartbeat.
	UpdateWanted bool `json:"update_wanted,omitempty"`
	// Last answer to a parent's "where is it now?"; only the latest is kept.
	Location *Location `json:"location,omitempty"`
	// A new parent-mode PIN set from کودک‌بان, kept only until the phone's
	// next heartbeat takes it (then the phone stores just its hash).
	PendingPin string `json:"pending_pin,omitempty"`
	// Apps a parent asked to remove from this phone; handed over in the next heartbeat.
	PendingUninstall []string `json:"pending_uninstall,omitempty"`
}

// Location is one fix from the phone, or why there is none (Error).
type Location struct {
	Lat       float64   `json:"lat"`
	Lon       float64   `json:"lon"`
	AccuracyM float64   `json:"accuracy_m"`
	Provider  string    `json:"provider,omitempty"`
	At        time.Time `json:"at"`              // when the fix was taken
	Checked   time.Time `json:"checked"`         // when the phone last answered, fix or not
	Error     string    `json:"error,omitempty"` // "permission" | "off" | "nofix"
}

// Invite lets another parent join an existing family (single use).
type Invite struct {
	Code     string    `json:"code"`
	FamilyID string    `json:"family_id"`
	By       string    `json:"by"` // parent ID
	Expires  time.Time `json:"expires"`
	// NewFamily: the code starts a separate family instead of joining FamilyID.
	NewFamily bool `json:"new_family,omitempty"`
}

type Pairing struct {
	Code    string    `json:"code"`
	ChildID string    `json:"child_id"`
	Expires time.Time `json:"expires"`
}

const (
	ReqPending  = "pending"
	ReqApproved = "approved"
	ReqDenied   = "denied"
)

type TimeRequest struct {
	ID       string    `json:"id"`
	ChildID  string    `json:"child_id"`
	DeviceID string    `json:"device_id"`
	Minutes  int       `json:"minutes"`
	Reason   string    `json:"reason"`
	Status   string    `json:"status"`
	Granted  int       `json:"granted,omitempty"`
	Created  time.Time `json:"created"`
	Decided  time.Time `json:"decided,omitempty"`
}

// Message is one line of the chat between a child and the family's parents,
// or (ChildID "parents-<family id>") of the parents' own chat.
type Message struct {
	ID      string `json:"id"`
	ChildID string `json:"child_id"`
	From    string `json:"from"`   // child | parent
	Author  string `json:"author"` // display name
	// ParentID: which parent wrote it (from = parent). In the parents' own
	// chat this is what tells "mine" from the other parent's.
	ParentID string `json:"parent_id,omitempty"`
	Text     string `json:"text"`
	// Photo is the id of an attached picture (GET …/photos/{id}); text is then an optional caption.
	Photo string `json:"photo,omitempty"`
	// Voice is the id of a voice message (GET …/voices/{id}, AAC in MP4), VoiceMs its length.
	Voice   string `json:"voice,omitempty"`
	VoiceMs int    `json:"voice_ms,omitempty"`
	// File is the id of an attached file or video (GET …/files/{id}).
	File     string `json:"file,omitempty"`
	FileName string `json:"file_name,omitempty"`
	FileSize int64  `json:"file_size,omitempty"`
	FileMime string `json:"file_mime,omitempty"`
	// ReplyTo is the id of the message this one answers.
	ReplyTo string `json:"reply_to,omitempty"`
	Edited  bool   `json:"edited,omitempty"`
	// Deleted: removed by its writer; text and attachment are gone.
	Deleted bool `json:"deleted,omitempty"`
	// Reactions: who → emoji; who is "child" or a parent's id.
	Reactions map[string]string `json:"reactions,omitempty"`
	Created   time.Time         `json:"created"`
	Read      bool              `json:"read"` // seen by the other side
}

type Alert struct {
	ID       string    `json:"id"`
	ChildID  string    `json:"child_id"`
	DeviceID string    `json:"device_id,omitempty"`
	Type     string    `json:"type"`
	Detail   string    `json:"detail,omitempty"`
	Created  time.Time `json:"created"`
	Acked    bool      `json:"acked"`
}

// State is the whole database. It is small (one or a few families) and is
// persisted as one JSON file; the store package hides this behind methods so
// it can move to SQLite when the product goes multi-tenant at scale.
type State struct {
	SchemaVersion int                     `json:"schema_version"`
	SetupCode     string                  `json:"setup_code,omitempty"`
	Families      map[string]*Family      `json:"families"`
	Parents       map[string]*Parent      `json:"parents"`
	Children      map[string]*Child       `json:"children"`
	Devices       map[string]*Device      `json:"devices"`
	Pairings      map[string]*Pairing     `json:"pairings"`
	Requests      map[string]*TimeRequest `json:"requests"`
	Alerts        map[string]*Alert       `json:"alerts"`
	Messages      map[string]*Message     `json:"messages"`
	Invites       map[string]*Invite      `json:"invites"`
}

func NewState() *State {
	return &State{
		SchemaVersion: 1,
		Families:      map[string]*Family{},
		Parents:       map[string]*Parent{},
		Children:      map[string]*Child{},
		Devices:       map[string]*Device{},
		Pairings:      map[string]*Pairing{},
		Requests:      map[string]*TimeRequest{},
		Alerts:        map[string]*Alert{},
		Messages:      map[string]*Message{},
		Invites:       map[string]*Invite{},
	}
}

// DefaultRules is what a new child starts with.
// DefaultTVRules: two hours a day, off at night; no phone apps to keep open.
func DefaultTVRules() Rules {
	return Rules{
		DailyLimitMin: 120,
		Schedules: []Schedule{
			{Name: "خواب", Kind: "sleep", Start: "22:00", End: "07:00"},
		},
		Apps:           []AppRule{},
		ApproveNewApps: true,
		BlockVPNApps:   true,
	}
}

func DefaultRules() Rules {
	return Rules{
		DailyLimitMin: 180,
		Schedules: []Schedule{
			{Name: "خواب", Kind: "sleep", Start: "22:00", End: "07:00"},
		},
		Apps: []AppRule{
			{Package: "com.android.dialer", Label: "تلفن", Mode: AppAlways},
			{Package: "com.google.android.dialer", Label: "تلفن", Mode: AppAlways},
			{Package: "com.samsung.android.dialer", Label: "تلفن", Mode: AppAlways},
			{Package: "com.google.android.apps.messaging", Label: "پیام‌ها", Mode: AppAlways},
			{Package: "com.samsung.android.messaging", Label: "پیام‌ها", Mode: AppAlways},
		},
		ApproveNewApps: true,
		BlockVPNApps:   true,
	}
}
