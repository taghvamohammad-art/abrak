package api

import (
	"math"
	"net/http"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

// POST /api/v1/children/{id}/locate — "where is it now?". Asks the child's
// connected phones for one fresh position; each answers on
// /api/v1/device/location and the parents get a "location" event.
func (s *Server) handleLocate(w http.ResponseWriter, r *http.Request, p model.Parent) {
	var devices []string
	err := s.st.View(func(st *model.State) error {
		c, err := s.childOf(st, p, r.PathValue("id"))
		if err != nil {
			return err
		}
		devices = s.childDevices(st, c.ID)
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	online := false
	for _, id := range devices {
		if s.hub.DeviceOnline(id) {
			online = true
		}
		s.hub.PublishDevice(id, Event{Type: "locate"})
	}
	writeJSON(w, http.StatusAccepted, map[string]any{"online": online, "devices": len(devices)})
}

// POST /api/v1/device/location — the phone's answer: a fix, or an error.
func (s *Server) handleDeviceLocation(w http.ResponseWriter, r *http.Request, d model.Device) {
	var in struct {
		Lat       float64 `json:"lat"`
		Lon       float64 `json:"lon"`
		AccuracyM float64 `json:"accuracy_m"`
		Provider  string  `json:"provider"`
		Time      int64   `json:"time"` // unix ms of the fix
		Error     string  `json:"error"`
	}
	if err := readJSON(r, &in); err != nil {
		writeStoreErr(w, err)
		return
	}
	now := s.cfg.Now()
	loc := &model.Location{At: now, Checked: now}
	switch in.Error {
	case "":
		if math.IsNaN(in.Lat) || math.IsNaN(in.Lon) || in.Lat < -90 || in.Lat > 90 || in.Lon < -180 || in.Lon > 180 ||
			in.AccuracyM < 0 || in.AccuracyM > 1e6 {
			writeErr(w, http.StatusBadRequest, "bad position")
			return
		}
		loc.Lat, loc.Lon, loc.AccuracyM, loc.Provider = in.Lat, in.Lon, in.AccuracyM, truncate(in.Provider, 20)
		// The fix's own time, unless the phone's clock is off.
		if t := time.UnixMilli(in.Time); in.Time > 0 && t.Before(now.Add(time.Minute)) && now.Sub(t) < 24*time.Hour {
			loc.At = t
		}
	case "permission", "off", "nofix":
		loc.Error = in.Error
	default:
		writeErr(w, http.StatusBadRequest, "bad error")
		return
	}
	var familyID string
	err := s.st.Update(func(st *model.State) error {
		dev := st.Devices[d.ID]
		c := st.Children[d.ChildID]
		if dev == nil || c == nil {
			return errNotFound
		}
		// A failed try doesn't hide the last good position.
		if loc.Error != "" && dev.Location != nil && dev.Location.Error == "" {
			keep := *dev.Location
			keep.Error = loc.Error
			keep.Checked = now
			loc = &keep
		}
		dev.Location = loc
		familyID = c.FamilyID
		return nil
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s.hub.PublishFamily(familyID, Event{Type: "location", ChildID: d.ChildID})
	w.WriteHeader(http.StatusNoContent)
}
