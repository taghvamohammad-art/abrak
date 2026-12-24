// Package selfupdate lets the server replace its own binary from the signed
// update index, so the owner can update it from کودک‌بان without touching
// RouterOS. The container image stays the entrypoint; newer binaries live in
// the data volume:
//
//	<data>/bin/abrak-server   the installed update
//	<data>/bin/current.json   {"code":N,"name":"0.1.N"} of that binary
//	<data>/bin/trying         an update was started but hasn't proven itself
//
// On start the image binary execs the installed one when it is newer. A new
// binary that never confirms (crashes on start) is rolled back on the next
// container start: the image binary finds "trying" still there and deletes
// the update.
package selfupdate

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"os"
	"path/filepath"
	"syscall"
)

// Meta identifies an installed binary.
type Meta struct {
	Code int    `json:"code"`
	Name string `json:"name"`
}

type paths struct{ dir, bin, meta, trying string }

func layout(data string) paths {
	d := filepath.Join(data, "bin")
	return paths{d, filepath.Join(d, "abrak-server"), filepath.Join(d, "current.json"), filepath.Join(d, "trying")}
}

func readMeta(p string) (Meta, error) {
	var m Meta
	b, err := os.ReadFile(p)
	if err != nil {
		return m, err
	}
	return m, json.Unmarshal(b, &m)
}

func exists(p string) bool { _, err := os.Stat(p); return err == nil }

// IsInstalled reports whether this process runs the binary from the data volume.
func IsInstalled(data string) bool {
	exe, err := os.Executable()
	if err != nil {
		return false
	}
	exe, _ = filepath.EvalSymlinks(exe)
	bin, _ := filepath.EvalSymlinks(layout(data).bin)
	return exe == bin
}

// Boot runs first in main. If an installed update is newer than this binary
// it replaces the process with it (and does not return). A failed previous
// attempt is rolled back instead.
func Boot(data string, myCode int) {
	if IsInstalled(data) {
		return
	}
	p := layout(data)
	m, err := readMeta(p.meta)
	if err != nil {
		return
	}
	if m.Code <= myCode {
		// The image itself is as new (installed by hand): drop the old update.
		os.Remove(p.bin)
		os.Remove(p.meta)
		os.Remove(p.trying)
		return
	}
	if exists(p.trying) {
		log.Printf("self-update: %s never confirmed a start; rolling back to the image version", m.Name)
		os.Remove(p.bin)
		os.Remove(p.meta)
		os.Remove(p.trying)
		return
	}
	if !exists(p.bin) {
		return
	}
	if err := execInto(p); err != nil {
		log.Printf("self-update: can't start %s: %v; staying on the image version", m.Name, err)
		os.Remove(p.trying)
	}
}

// Install copies src (verified against sha256) into the data volume as the
// binary to run next.
func Install(data, src, sha string, m Meta) error {
	p := layout(data)
	if err := os.MkdirAll(p.dir, 0o755); err != nil {
		return err
	}
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	tmp := p.bin + ".new"
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
	if err != nil {
		return err
	}
	h := sha256.New()
	_, err = io.Copy(io.MultiWriter(out, h), in)
	if cerr := out.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		os.Remove(tmp)
		return err
	}
	if got := hex.EncodeToString(h.Sum(nil)); got != sha {
		os.Remove(tmp)
		return fmt.Errorf("hash mismatch: %s", got)
	}
	if err := os.Rename(tmp, p.bin); err != nil {
		return err
	}
	b, _ := json.Marshal(m)
	if err := os.WriteFile(p.meta, b, 0o644); err != nil {
		return err
	}
	// Unproven until it has run a minute (Confirm). Only a fresh install is
	// on trial: a proven binary is no longer rolled back when a later start
	// is cut short (a router reboot, a container stop in its first minute).
	return os.WriteFile(p.trying, nil, 0o644)
}

// Promote copies the running installed binary over the image's own binary
// (imageBin, the container entrypoint), once it has proven itself for a
// while. Until then an old image binary decides at every container start,
// and older ones roll the update back whenever a start was cut short in its
// first minute, which dropped a server back to its image version for good.
// RouterOS keeps the container's root directory, so the copy stays.
func Promote(data, imageBin string) error {
	if !IsInstalled(data) || exists(layout(data).trying) {
		return nil
	}
	if _, err := os.Stat(imageBin); err != nil {
		return err
	}
	src, err := os.Executable()
	if err != nil {
		return err
	}
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	tmp := imageBin + ".new"
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
	if err != nil {
		return err
	}
	_, err = io.Copy(out, in)
	if cerr := out.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		os.Remove(tmp)
		return err
	}
	return os.Rename(tmp, imageBin)
}

// Restart replaces the running process with the installed binary. It only
// returns on failure.
func Restart(data string) error {
	p := layout(data)
	if !exists(p.bin) {
		return errors.New("no installed update")
	}
	err := execInto(p)
	os.Remove(p.trying)
	return err
}

// Confirm marks the running binary as good (call once it serves requests).
func Confirm(data string) {
	if IsInstalled(data) {
		os.Remove(layout(data).trying)
	}
}

func execInto(p paths) error {
	args := append([]string{p.bin}, os.Args[1:]...)
	return syscall.Exec(p.bin, args, os.Environ())
}
