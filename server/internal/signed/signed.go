// Package signed implements the Ed25519 envelope used for discovery.json and
// the update manifest. The exact same format is verified by the Android apps:
//
//	{"payload": "<base64 of payload JSON bytes>", "sig": "<base64 Ed25519 signature of those bytes>", "key_id": "..."}
//
// The signature covers the raw payload bytes, so no JSON canonicalisation is
// needed on either side.
package signed

import (
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"strings"
)

type Envelope struct {
	Payload string `json:"payload"`
	Sig     string `json:"sig"`
	KeyID   string `json:"key_id"`
}

// KeyID is a short fingerprint of a public key (first 8 bytes of SHA-256, hex).
func KeyID(pub ed25519.PublicKey) string {
	h := sha256.Sum256(pub)
	return fmt.Sprintf("%x", h[:8])
}

func Sign(priv ed25519.PrivateKey, payload []byte) Envelope {
	pub := priv.Public().(ed25519.PublicKey)
	return Envelope{
		Payload: base64.StdEncoding.EncodeToString(payload),
		Sig:     base64.StdEncoding.EncodeToString(ed25519.Sign(priv, payload)),
		KeyID:   KeyID(pub),
	}
}

var ErrBadSignature = errors.New("signature verification failed")

// Verify checks the envelope against any of the given public keys and returns
// the payload bytes.
func Verify(env Envelope, pubs ...ed25519.PublicKey) ([]byte, error) {
	payload, err := base64.StdEncoding.DecodeString(env.Payload)
	if err != nil {
		return nil, fmt.Errorf("payload: %w", err)
	}
	sig, err := base64.StdEncoding.DecodeString(env.Sig)
	if err != nil {
		return nil, fmt.Errorf("sig: %w", err)
	}
	for _, p := range pubs {
		if ed25519.Verify(p, payload, sig) {
			return payload, nil
		}
	}
	return nil, ErrBadSignature
}

func ParseEnvelope(b []byte) (Envelope, error) {
	var e Envelope
	err := json.Unmarshal(b, &e)
	if err == nil && (e.Payload == "" || e.Sig == "") {
		err = errors.New("envelope missing payload or sig")
	}
	return e, err
}

// GenerateKey returns a new key pair.
func GenerateKey() (ed25519.PublicKey, ed25519.PrivateKey, error) {
	return ed25519.GenerateKey(rand.Reader)
}

// Private keys are stored as base64 of the 32-byte seed; public keys as
// base64 of the 32-byte key. Both are one line, easy to paste into GitHub
// Secrets or Android BuildConfig.

func EncodePrivate(k ed25519.PrivateKey) string {
	return base64.StdEncoding.EncodeToString(k.Seed())
}

func EncodePublic(k ed25519.PublicKey) string {
	return base64.StdEncoding.EncodeToString(k)
}

func DecodePrivate(s string) (ed25519.PrivateKey, error) {
	b, err := base64.StdEncoding.DecodeString(strings.TrimSpace(s))
	if err != nil {
		return nil, err
	}
	if len(b) != ed25519.SeedSize {
		return nil, fmt.Errorf("private key must be %d bytes, got %d", ed25519.SeedSize, len(b))
	}
	return ed25519.NewKeyFromSeed(b), nil
}

func DecodePublic(s string) (ed25519.PublicKey, error) {
	b, err := base64.StdEncoding.DecodeString(strings.TrimSpace(s))
	if err != nil {
		return nil, err
	}
	if len(b) != ed25519.PublicKeySize {
		return nil, fmt.Errorf("public key must be %d bytes, got %d", ed25519.PublicKeySize, len(b))
	}
	return ed25519.PublicKey(b), nil
}

// ReadPrivate reads a private key from a file, or from the value itself if
// it starts with "env:" (env:NAME reads environment variable NAME).
func ReadPrivate(ref string) (ed25519.PrivateKey, error) {
	if name, ok := strings.CutPrefix(ref, "env:"); ok {
		v := os.Getenv(name)
		if v == "" {
			return nil, fmt.Errorf("environment variable %s is empty", name)
		}
		return DecodePrivate(v)
	}
	b, err := os.ReadFile(ref)
	if err != nil {
		return nil, err
	}
	return DecodePrivate(string(b))
}

func ReadPublic(ref string) (ed25519.PublicKey, error) {
	if b, err := os.ReadFile(ref); err == nil {
		return DecodePublic(string(b))
	}
	return DecodePublic(ref)
}
