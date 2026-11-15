package api

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"os"
	"testing"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

// A tiny but real JPEG header is enough for content sniffing.
var jpegBytes = append([]byte{0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00}, bytes.Repeat([]byte{1}, 200)...)

func (e *env) raw(method, path, tok string, body []byte, want int) []byte {
	e.t.Helper()
	req, _ := http.NewRequest(method, e.ts.URL+path, bytes.NewReader(body))
	if tok != "" {
		req.Header.Set("Authorization", "Bearer "+tok)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		e.t.Fatal(err)
	}
	defer resp.Body.Close()
	out, _ := io.ReadAll(resp.Body)
	if resp.StatusCode != want {
		e.t.Fatalf("%s %s: status %d, want %d (%s)", method, path, resp.StatusCode, want, out)
	}
	return out
}

func TestChatPhotos(t *testing.T) {
	e := newEnv(t)
	e.srv.cfg.PhotoDir = t.TempDir()
	ptok, cid, dtok, _ := e.setupFamily()

	// Parent → child, with a caption.
	var m model.Message
	out := e.raw("POST", "/api/v1/children/"+cid+"/photos?text="+url.QueryEscape("ببین!"), ptok, jpegBytes, 201)
	if err := json.Unmarshal(out, &m); err != nil || m.Photo == "" || m.Text != "ببین!" || m.From != "parent" {
		t.Fatalf("parent photo %s %v", out, err)
	}
	if got := e.raw("GET", "/api/v1/device/photos/"+m.Photo, dtok, nil, 200); !bytes.Equal(got, jpegBytes) {
		t.Fatal("child got a different picture")
	}
	if got := e.raw("GET", "/api/v1/children/"+cid+"/photos/"+m.Photo, ptok, nil, 200); !bytes.Equal(got, jpegBytes) {
		t.Fatal("parent got a different picture")
	}

	// Child → parent without a caption.
	var c model.Message
	json.Unmarshal(e.raw("POST", "/api/v1/device/photos", dtok, jpegBytes, 201), &c)
	if c.Photo == "" || c.From != "child" || c.Text != "" {
		t.Fatalf("child photo %+v", c)
	}

	// Not a picture, too big, unknown id, no token.
	e.raw("POST", "/api/v1/device/photos", dtok, []byte("hello, not an image"), 400)
	e.raw("POST", "/api/v1/device/photos", dtok, append(append([]byte{}, jpegBytes...), make([]byte, photoMaxBytes)...), 400)
	e.raw("GET", "/api/v1/device/photos/pho_nope", dtok, nil, 404)
	e.raw("GET", "/api/v1/device/photos/"+m.Photo, "", nil, 401)
	e.raw("GET", "/api/v1/device/photos/..%2F..%2Fstate.json", dtok, nil, 404)

	// Old messages drop out after 200; their pictures go with them.
	for i := 0; i < messagesKept; i++ {
		e.do("POST", "/api/v1/children/"+cid+"/messages", ptok, map[string]string{"text": "x"}, 201, nil)
	}
	if _, err := os.Stat(e.srv.photoPath(m.Photo)); !os.IsNotExist(err) {
		t.Fatalf("old photo still on disk: %v", err)
	}
}
