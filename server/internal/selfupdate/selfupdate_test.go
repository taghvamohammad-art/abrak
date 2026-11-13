package selfupdate

import (
	"crypto/sha256"
	"encoding/hex"
	"os"
	"path/filepath"
	"testing"
)

func TestInstallVerifiesHash(t *testing.T) {
	data := t.TempDir()
	src := filepath.Join(t.TempDir(), "bin")
	os.WriteFile(src, []byte("new server"), 0o644)
	sum := sha256.Sum256([]byte("new server"))
	if err := Install(data, src, "00", Meta{Code: 9, Name: "0.1.9"}); err == nil {
		t.Fatal("wrong hash must be refused")
	}
	if err := Install(data, src, hex.EncodeToString(sum[:]), Meta{Code: 9, Name: "0.1.9"}); err != nil {
		t.Fatal(err)
	}
	m, err := readMeta(layout(data).meta)
	if err != nil || m.Code != 9 {
		t.Fatalf("meta %+v %v", m, err)
	}
	if st, _ := os.Stat(layout(data).bin); st.Mode().Perm()&0o100 == 0 {
		t.Fatal("binary must be executable")
	}
}

func TestBootRollsBackAFailedUpdate(t *testing.T) {
	data := t.TempDir()
	p := layout(data)
	os.MkdirAll(p.dir, 0o755)
	os.WriteFile(p.bin, []byte("x"), 0o755)
	os.WriteFile(p.meta, []byte(`{"code":20,"name":"0.1.20"}`), 0o644)
	os.WriteFile(p.trying, nil, 0o644) // previous start never confirmed
	Boot(data, 10)                     // must not exec; rolls back instead
	if exists(p.bin) || exists(p.meta) || exists(p.trying) {
		t.Fatal("failed update should be removed")
	}
}

func TestBootIgnoresOlderUpdate(t *testing.T) {
	data := t.TempDir()
	p := layout(data)
	os.MkdirAll(p.dir, 0o755)
	os.WriteFile(p.bin, []byte("x"), 0o755)
	os.WriteFile(p.meta, []byte(`{"code":5,"name":"0.1.5"}`), 0o644)
	Boot(data, 10) // the image is newer (installed by hand)
	if exists(p.bin) || exists(p.meta) {
		t.Fatal("older update should be removed")
	}
}
