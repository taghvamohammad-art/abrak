package api

import (
	"bytes"
	"encoding/json"
	"testing"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

// The start of an M4A file: box size, "ftyp", brand.
var m4aBytes = append([]byte{0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'M', '4', 'A', ' '}, bytes.Repeat([]byte{2}, 300)...)

func TestVoiceMessages(t *testing.T) {
	e := newEnv(t)
	e.srv.cfg.PhotoDir = t.TempDir()
	ptok, cid, dtok, _ := e.setupFamily()

	var m model.Message
	json.Unmarshal(e.raw("POST", "/api/v1/device/voices?ms=4200", dtok, m4aBytes, 201), &m)
	if m.Voice == "" || m.VoiceMs != 4200 || m.From != "child" {
		t.Fatalf("child voice %+v", m)
	}
	if got := e.raw("GET", "/api/v1/children/"+cid+"/voices/"+m.Voice, ptok, nil, 200); !bytes.Equal(got, m4aBytes) {
		t.Fatal("parent got a different recording")
	}
	var p model.Message
	json.Unmarshal(e.raw("POST", "/api/v1/children/"+cid+"/voices?ms=1500", ptok, m4aBytes, 201), &p)
	if got := e.raw("GET", "/api/v1/device/voices/"+p.Voice, dtok, nil, 200); !bytes.Equal(got, m4aBytes) {
		t.Fatal("child got a different recording")
	}

	e.raw("POST", "/api/v1/device/voices?ms=100", dtok, m4aBytes, 400)   // too short
	e.raw("POST", "/api/v1/device/voices?ms=2000", dtok, jpegBytes, 400) // not MP4
	e.raw("GET", "/api/v1/device/voices/voi_nope", dtok, nil, 404)       // not theirs
}
