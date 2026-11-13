// abrakctl: offline tool for keys, discovery.json, certificates and the
// signed update index. Run on your own PC (or in CI for "release").
package main

import (
	"crypto/ed25519"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"github.com/taghvamohammad-art/abrak/server/internal/pki"
	"github.com/taghvamohammad-art/abrak/server/internal/signed"
	"github.com/taghvamohammad-art/abrak/server/internal/updates"
)

const usage = `abrakctl <command> [flags]

  keygen     -out DIR -name NAME          new Ed25519 key pair (NAME.key, NAME.pub)
  discovery  -key KEY -server URL[,URL] -pin PIN -out FILE
                                          signed discovery.json
  verify     -pub PUB -in FILE            verify a signed file and print its payload
  gen-ca     -out DIR                     private CA (ca.crt, ca.key)
  gen-cert   -ca DIR -ip IP[,IP] [-dns NAME] -out DIR
                                          server.crt / server.key signed by the CA
  pin        -cert FILE                   print sha256/... pin of a certificate
  release    -key KEY [-index FILE] -app PKG -version-code N -version-name V
             -min-sdk N -apk FILE -apk-url URL [-patch FROMCODE:OLDAPK:PATCH:URL ...]
             [-notes TEXT] -out FILE      add/replace one app in the signed update index

KEY may be a file or env:VARNAME.`

func main() {
	if len(os.Args) < 2 {
		fmt.Fprintln(os.Stderr, usage)
		os.Exit(2)
	}
	cmd, args := os.Args[1], os.Args[2:]
	var err error
	switch cmd {
	case "keygen":
		err = keygen(args)
	case "discovery":
		err = discovery(args)
	case "verify":
		err = verify(args)
	case "gen-ca":
		err = genCA(args)
	case "gen-cert":
		err = genCert(args)
	case "pin":
		err = pin(args)
	case "release":
		err = release(args)
	default:
		fmt.Fprintln(os.Stderr, usage)
		os.Exit(2)
	}
	if err != nil {
		fmt.Fprintln(os.Stderr, "error:", err)
		os.Exit(1)
	}
}

func keygen(args []string) error {
	fs := flag.NewFlagSet("keygen", flag.ExitOnError)
	out := fs.String("out", ".", "output directory")
	name := fs.String("name", "signing", "key name")
	fs.Parse(args)
	pub, priv, err := signed.GenerateKey()
	if err != nil {
		return err
	}
	if err := os.MkdirAll(*out, 0o700); err != nil {
		return err
	}
	kp := filepath.Join(*out, *name+".key")
	if _, err := os.Stat(kp); err == nil {
		return fmt.Errorf("%s already exists; refusing to overwrite", kp)
	}
	if err := os.WriteFile(kp, []byte(signed.EncodePrivate(priv)+"\n"), 0o600); err != nil {
		return err
	}
	if err := os.WriteFile(filepath.Join(*out, *name+".pub"), []byte(signed.EncodePublic(pub)+"\n"), 0o644); err != nil {
		return err
	}
	fmt.Printf("private key: %s  (keep secret, back it up)\npublic key:  %s\nkey id:      %s\n",
		kp, signed.EncodePublic(pub), signed.KeyID(pub))
	return nil
}

type discoveryServer struct {
	URL string `json:"url"`
	Pin string `json:"pin"`
}

type discoveryPayload struct {
	V        int               `json:"v"`
	IssuedAt int64             `json:"issued_at"`
	Servers  []discoveryServer `json:"servers"`
}

func discovery(args []string) error {
	fs := flag.NewFlagSet("discovery", flag.ExitOnError)
	key := fs.String("key", "", "discovery signing key")
	servers := fs.String("server", "", "comma-separated server URLs, in priority order")
	pinv := fs.String("pin", "", "CA pin (sha256/...), from server log or `abrakctl pin`")
	out := fs.String("out", "discovery.json", "output file")
	fs.Parse(args)
	if *key == "" || *servers == "" || *pinv == "" {
		return fmt.Errorf("-key, -server and -pin are required")
	}
	if !strings.HasPrefix(*pinv, "sha256/") {
		return fmt.Errorf("pin must look like sha256/...")
	}
	priv, err := signed.ReadPrivate(*key)
	if err != nil {
		return err
	}
	p := discoveryPayload{V: 1, IssuedAt: time.Now().Unix()}
	for _, u := range strings.Split(*servers, ",") {
		u = strings.TrimRight(strings.TrimSpace(u), "/")
		if !strings.HasPrefix(u, "https://") {
			return fmt.Errorf("server URL must start with https:// (%s)", u)
		}
		p.Servers = append(p.Servers, discoveryServer{URL: u, Pin: *pinv})
	}
	return writeSigned(*out, priv, p)
}

func writeSigned(path string, priv ed25519.PrivateKey, v any) error {
	payload, err := json.Marshal(v)
	if err != nil {
		return err
	}
	env := signed.Sign(priv, payload)
	b, _ := json.MarshalIndent(env, "", "  ")
	if err := os.WriteFile(path, append(b, '\n'), 0o644); err != nil {
		return err
	}
	fmt.Printf("wrote %s (key id %s)\n", path, env.KeyID)
	return nil
}

func verify(args []string) error {
	fs := flag.NewFlagSet("verify", flag.ExitOnError)
	pubRef := fs.String("pub", "", "public key file or base64")
	in := fs.String("in", "", "signed file")
	fs.Parse(args)
	pub, err := signed.ReadPublic(*pubRef)
	if err != nil {
		return err
	}
	b, err := os.ReadFile(*in)
	if err != nil {
		return err
	}
	env, err := signed.ParseEnvelope(b)
	if err != nil {
		return err
	}
	payload, err := signed.Verify(env, pub)
	if err != nil {
		return err
	}
	fmt.Println("signature OK")
	var pretty any
	json.Unmarshal(payload, &pretty)
	o, _ := json.MarshalIndent(pretty, "", "  ")
	fmt.Println(string(o))
	return nil
}

func genCA(args []string) error {
	fs := flag.NewFlagSet("gen-ca", flag.ExitOnError)
	out := fs.String("out", "ca", "output directory")
	fs.Parse(args)
	if _, err := os.Stat(filepath.Join(*out, "ca.key")); err == nil {
		return fmt.Errorf("%s/ca.key exists; refusing to overwrite", *out)
	}
	c, err := pki.CreateCA(*out, "Abrak Private CA")
	if err != nil {
		return err
	}
	fmt.Printf("CA written to %s\npin: %s\n", *out, pki.Pin(c))
	return nil
}

func genCert(args []string) error {
	fs := flag.NewFlagSet("gen-cert", flag.ExitOnError)
	ca := fs.String("ca", "ca", "CA directory")
	ip := fs.String("ip", "", "comma-separated IPs")
	dns := fs.String("dns", "", "comma-separated DNS names")
	out := fs.String("out", "tls", "output directory")
	fs.Parse(args)
	if err := pki.CreateServerCert(*ca, *out, split(*ip), split(*dns)); err != nil {
		return err
	}
	fmt.Printf("server.crt and server.key written to %s\n", *out)
	return nil
}

func pin(args []string) error {
	fs := flag.NewFlagSet("pin", flag.ExitOnError)
	cert := fs.String("cert", "", "certificate PEM file")
	fs.Parse(args)
	p, err := pki.PinFile(*cert)
	if err != nil {
		return err
	}
	fmt.Println(p)
	return nil
}

type patchFlags []string

func (p *patchFlags) String() string     { return strings.Join(*p, " ") }
func (p *patchFlags) Set(v string) error { *p = append(*p, v); return nil }

func release(args []string) error {
	fs := flag.NewFlagSet("release", flag.ExitOnError)
	key := fs.String("key", "", "update signing key")
	indexIn := fs.String("index", "", "existing signed index to extend (optional)")
	app := fs.String("app", "", "package name, e.g. ir.abrak.kid")
	vc := fs.Int("version-code", 0, "versionCode")
	vn := fs.String("version-name", "", "versionName")
	minSDK := fs.Int("min-sdk", 26, "minSdk")
	apk := fs.String("apk", "", "new APK file")
	apkURL := fs.String("apk-url", "", "public download URL of the APK")
	notes := fs.String("notes", "", "release notes")
	out := fs.String("out", "index.json", "output file")
	var patches patchFlags
	fs.Var(&patches, "patch", "FROMCODE:OLDAPK:PATCHFILE:URL (repeatable)")
	fs.Parse(args)
	if *key == "" || *app == "" || *vc <= 0 || *apk == "" || *apkURL == "" {
		return fmt.Errorf("-key, -app, -version-code, -apk and -apk-url are required")
	}
	priv, err := signed.ReadPrivate(*key)
	if err != nil {
		return err
	}
	ix := &updates.Index{V: 1, Apps: map[string]updates.Release{}}
	if *indexIn != "" {
		b, err := os.ReadFile(*indexIn)
		if err != nil {
			return err
		}
		env, err := signed.ParseEnvelope(b)
		if err != nil {
			return err
		}
		// Must be signed by the same key: never extend an index we can't trust.
		payload, err := signed.Verify(env, priv.Public().(ed25519.PublicKey))
		if err != nil {
			return fmt.Errorf("existing index: %w", err)
		}
		if ix, err = updates.ParseIndex(payload); err != nil {
			return err
		}
	}
	apkFile, err := describe(*apk, *apkURL)
	if err != nil {
		return err
	}
	rel := updates.Release{VersionCode: *vc, VersionName: *vn, MinSDK: *minSDK, Notes: *notes, APK: apkFile, Patches: []updates.Patch{}}
	for _, p := range patches {
		parts := strings.SplitN(p, ":", 4)
		if len(parts) != 4 {
			return fmt.Errorf("bad -patch %q", p)
		}
		from, err := strconv.Atoi(parts[0])
		if err != nil {
			return fmt.Errorf("bad -patch version %q", parts[0])
		}
		oldSHA, _, err := hashFile(parts[1])
		if err != nil {
			return err
		}
		pf, err := describe(parts[2], parts[3])
		if err != nil {
			return err
		}
		// A patch that isn't meaningfully smaller than the APK is useless.
		if pf.Size >= apkFile.Size*9/10 {
			fmt.Printf("skipping patch from %d: %d bytes vs APK %d\n", from, pf.Size, apkFile.Size)
			continue
		}
		rel.Patches = append(rel.Patches, updates.Patch{FromVersionCode: from, FromSHA256: oldSHA, File: pf})
	}
	// Builds can finish out of order (re-runs): never replace a newer release.
	if old, ok := ix.Apps[*app]; ok && old.VersionCode > rel.VersionCode {
		fmt.Fprintf(os.Stderr, "%s: index already has %d, keeping it over %d\n", *app, old.VersionCode, rel.VersionCode)
		rel = old
	}
	ix.Apps[*app] = rel
	ix.IssuedAt = time.Now().Unix()
	return writeSigned(*out, priv, ix)
}

func describe(path, url string) (updates.File, error) {
	sha, size, err := hashFile(path)
	if err != nil {
		return updates.File{}, err
	}
	return updates.File{URL: url, SHA256: sha, Size: size}, nil
}

func hashFile(path string) (string, int64, error) {
	f, err := os.Open(path)
	if err != nil {
		return "", 0, err
	}
	defer f.Close()
	h := sha256.New()
	n, err := io.Copy(h, f)
	if err != nil {
		return "", 0, err
	}
	return hex.EncodeToString(h.Sum(nil)), n, nil
}

func split(s string) []string {
	var out []string
	for _, p := range strings.Split(s, ",") {
		if p = strings.TrimSpace(p); p != "" {
			out = append(out, p)
		}
	}
	return out
}
