package api

import (
	"bytes"
	"encoding/json"
	"os"
	"testing"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

// Reply, edit, react, delete and files, from both sides.
func TestMessengerExtras(t *testing.T) {
	e := newEnv(t)
	e.srv.cfg.PhotoDir = t.TempDir()
	ptok, cid, dtok, _ := e.setupFamily()
	base := "/api/v1/children/" + cid

	var kid model.Message
	e.do("POST", "/api/v1/device/messages", dtok, map[string]any{"text": "سلام"}, 201, &kid)
	var reply model.Message
	e.do("POST", base+"/messages", ptok, map[string]any{"text": "سلام عزیزم", "reply_to": kid.ID}, 201, &reply)
	if reply.ReplyTo != kid.ID {
		t.Fatalf("reply_to %q", reply.ReplyTo)
	}
	var stray model.Message
	e.do("POST", base+"/messages", ptok, map[string]any{"text": "x", "reply_to": "msg_nope"}, 201, &stray)
	if stray.ReplyTo != "" {
		t.Fatal("reply to a message of no chat kept")
	}

	// Edit: only your own text.
	var edited model.Message
	e.do("PATCH", base+"/messages/"+reply.ID, ptok, map[string]any{"text": "سلام پسرم"}, 200, &edited)
	if !edited.Edited || edited.Text != "سلام پسرم" {
		t.Fatalf("edit %+v", edited)
	}
	e.do("PATCH", base+"/messages/"+kid.ID, ptok, map[string]any{"text": "hack"}, 403, nil)
	e.do("PATCH", "/api/v1/device/messages/"+reply.ID, dtok, map[string]any{"text": "hack"}, 403, nil)

	// Reactions: one per person, "" takes it back.
	var r1 model.Message
	e.do("POST", "/api/v1/device/messages/"+reply.ID+"/react", dtok, map[string]any{"emoji": "❤️"}, 200, &r1)
	e.do("POST", base+"/messages/"+reply.ID+"/react", ptok, map[string]any{"emoji": "👍"}, 200, &r1)
	if r1.Reactions["child"] != "❤️" || len(r1.Reactions) != 2 {
		t.Fatalf("reactions %+v", r1.Reactions)
	}
	var r2 model.Message // fresh: decoding into r1 would merge the maps
	e.do("POST", "/api/v1/device/messages/"+reply.ID+"/react", dtok, map[string]any{"emoji": ""}, 200, &r2)
	if _, ok := r2.Reactions["child"]; ok || len(r2.Reactions) != 1 {
		t.Fatalf("after taking back %+v", r2.Reactions)
	}

	// A file from the child, fetched by the parent; then deleted for everyone.
	pdf := append([]byte("%PDF-1.4\n"), bytes.Repeat([]byte{1}, 500)...)
	var f model.Message
	json.Unmarshal(e.raw("POST", "/api/v1/device/files?name=مشق.pdf", dtok, pdf, 201), &f)
	if f.File == "" || f.FileName != "مشق.pdf" || f.FileSize != int64(len(pdf)) || f.FileMime != "application/pdf" {
		t.Fatalf("file %+v", f)
	}
	if got := e.raw("GET", base+"/files/"+f.File, ptok, nil, 200); !bytes.Equal(got, pdf) {
		t.Fatal("parent got a different file")
	}
	e.do("DELETE", base+"/messages/"+f.ID, ptok, nil, 403, nil)
	var gone model.Message
	e.do("DELETE", "/api/v1/device/messages/"+f.ID, dtok, nil, 200, &gone)
	if !gone.Deleted || gone.File != "" || gone.Text != "" {
		t.Fatalf("deleted %+v", gone)
	}
	if _, err := os.Stat(e.srv.photoPath(f.File)); !os.IsNotExist(err) {
		t.Fatal("deleted message kept its file")
	}
	e.raw("GET", base+"/files/"+f.File, ptok, nil, 404)
	e.do("POST", base+"/messages/"+f.ID+"/react", ptok, map[string]any{"emoji": "👍"}, 400, nil)

	// The parents' chat has all of it too; typing is just an event.
	var pm model.Message
	e.do("POST", "/api/v1/children/parents/messages", ptok, map[string]any{"text": "سلام"}, 201, &pm)
	e.do("PATCH", "/api/v1/children/parents/messages/"+pm.ID, ptok, map[string]any{"text": "سلام!"}, 200, nil)
	e.do("POST", "/api/v1/children/parents/typing", ptok, nil, 204, nil)
	e.do("POST", "/api/v1/device/typing", dtok, nil, 204, nil)
	// A child's message can't be reached through the parents' chat.
	e.do("DELETE", "/api/v1/children/parents/messages/"+kid.ID, ptok, nil, 404, nil)
}

// A forgotten parent-mode PIN, reset from کودک‌بان: handed over once.
func TestDevicePinReset(t *testing.T) {
	e := newEnv(t)
	ptok, _, dtok, devID := e.setupFamily()
	e.do("POST", "/api/v1/devices/"+devID+"/pin", ptok, map[string]any{"pin": "12a4"}, 400, nil)
	e.do("POST", "/api/v1/devices/"+devID+"/pin", ptok, map[string]any{"pin": "4821"}, 202, nil)
	hb := map[string]any{"policy_version": 1, "date": "2026-11-24", "used_min": 0}
	var r1, r2 map[string]any
	e.do("POST", "/api/v1/device/heartbeat", dtok, hb, 200, &r1)
	e.do("POST", "/api/v1/device/heartbeat", dtok, hb, 200, &r2)
	if r1["new_pin"] != "4821" || r2["new_pin"] != nil {
		t.Fatalf("first %v, second %v", r1["new_pin"], r2["new_pin"])
	}
}

// Removing an app from the child's phone: queued, handed over once.
func TestUninstallApp(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()
	e.do("POST", "/api/v1/children/"+cid+"/uninstall", ptok, map[string]any{"pkg": "ir.abrak.kid"}, 400, nil)
	e.do("POST", "/api/v1/children/"+cid+"/uninstall", ptok, map[string]any{"pkg": "rm -rf"}, 400, nil)
	e.do("POST", "/api/v1/children/"+cid+"/uninstall", ptok, map[string]any{"pkg": "com.supercell.clashroyale"}, 202, nil)
	hb := map[string]any{"policy_version": 1, "date": "2026-12-14", "used_min": 0}
	var r1, r2 map[string]any
	e.do("POST", "/api/v1/device/heartbeat", dtok, hb, 200, &r1)
	e.do("POST", "/api/v1/device/heartbeat", dtok, hb, 200, &r2)
	if l, _ := r1["uninstall"].([]any); len(l) != 1 || l[0] != "com.supercell.clashroyale" || r2["uninstall"] != nil {
		t.Fatalf("first %v, second %v", r1["uninstall"], r2["uninstall"])
	}
}

// A version that confirms keeps getting the PIN and uninstalls until it does.
func TestPendingUntilAcked(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, did := e.setupFamily()
	e.do("POST", "/api/v1/devices/"+did+"/pin", ptok, map[string]any{"pin": "4821"}, 202, nil)
	e.do("POST", "/api/v1/children/"+cid+"/uninstall", ptok, map[string]any{"pkg": "com.example.game"}, 202, nil)
	hb := func(extra map[string]any) map[string]any {
		m := map[string]any{"policy_version": 1, "date": "2026-12-14", "used_min": 0, "acks": true}
		for k, v := range extra {
			m[k] = v
		}
		var r map[string]any
		e.do("POST", "/api/v1/device/heartbeat", dtok, m, 200, &r)
		return r
	}
	// Reply lost: the next heartbeat (no confirmation) gets them again.
	hb(nil)
	r := hb(nil)
	if r["new_pin"] != "4821" || r["uninstall"] == nil {
		t.Fatalf("not resent: %v", r)
	}
	r = hb(map[string]any{"pin_applied": true, "uninstalled": []string{"com.example.game"}})
	if r["new_pin"] != nil || r["uninstall"] != nil {
		t.Fatalf("still pending after ack: %v", r)
	}
}


// A TV whose profile lost its "tv" kind gets it back from its heartbeat.
func TestTVKindRestored(t *testing.T) {
	e := newEnv(t)
	ptok, cid, dtok, _ := e.setupFamily()
	var r map[string]any
	e.do("POST", "/api/v1/device/heartbeat", dtok, map[string]any{"policy_version": 1, "date": "2026-12-14", "used_min": 0, "tv": true}, 200, &r)
	var d map[string]any
	e.do("GET", "/api/v1/children/"+cid, ptok, nil, 200, &d)
	if d["kind"] != "tv" {
		t.Fatalf("kind = %v", d["kind"])
	}
}
