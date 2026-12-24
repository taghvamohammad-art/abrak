// abrak-server: backend for the کودک‌بان (parent) and ابرک (child) apps.
//
// All configuration is through environment variables so it maps directly to
// RouterOS container envs:
//
//	ABRAK_DATA         data directory (default /data)
//	ABRAK_LISTEN       listen address (default :8443)
//	ABRAK_TLS_CERT     default $ABRAK_DATA/tls/server.crt
//	ABRAK_TLS_KEY      default $ABRAK_DATA/tls/server.key
//	ABRAK_INSECURE_HTTP=1  serve plain HTTP (only for local testing)
//	ABRAK_TIMEZONE     default Asia/Tehran
//	ABRAK_OFFLINE_ALERT  e.g. 30m (default)
//	ABRAK_UPDATE_SOURCE  URL of signed update index on GitHub (optional)
//	ABRAK_UPDATE_PUBKEY  base64 Ed25519 public key that signs the update index
package main

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/hex"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strconv"
	"syscall"
	"time"
	_ "time/tzdata" // the scratch container has no zoneinfo

	"github.com/taghvamohammad-art/abrak/server/internal/api"
	"github.com/taghvamohammad-art/abrak/server/internal/selfupdate"
	"github.com/taghvamohammad-art/abrak/server/internal/signed"
	"github.com/taghvamohammad-art/abrak/server/internal/store"
	"github.com/taghvamohammad-art/abrak/server/internal/turn"
	"github.com/taghvamohammad-art/abrak/server/internal/updates"
)

var (
	version     = "dev"
	versionCode = "0" // CI run number; compared with the update index
)

func env(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func main() {
	log.SetFlags(log.LstdFlags | log.LUTC)
	data := env("ABRAK_DATA", "/data")
	myCode, _ := strconv.Atoi(versionCode)
	// A newer server installed from the app replaces this process here.
	selfupdate.Boot(data, myCode)
	st, err := store.Open(filepath.Join(data, "state.json"))
	if err != nil {
		log.Fatalf("open store: %v", err)
	}

	offline, err := time.ParseDuration(env("ABRAK_OFFLINE_ALERT", "30m"))
	if err != nil {
		log.Fatalf("ABRAK_OFFLINE_ALERT: %v", err)
	}

	var mirror *updates.Mirror
	if pk := os.Getenv("ABRAK_UPDATE_PUBKEY"); pk != "" {
		pub, err := signed.DecodePublic(pk)
		if err != nil {
			log.Fatalf("ABRAK_UPDATE_PUBKEY: %v", err)
		}
		mirror = &updates.Mirror{Dir: filepath.Join(data, "updates"), Source: os.Getenv("ABRAK_UPDATE_SOURCE"), Pub: pub}
		if err := mirror.Load(); err != nil {
			log.Printf("update mirror: %v", err)
		}
	} else {
		log.Printf("update mirror disabled (ABRAK_UPDATE_PUBKEY not set)")
	}

	turnURLs, turnSecret, relay := callRelay(data)

	srv := api.New(api.Config{
		DefaultTimezone: env("ABRAK_TIMEZONE", "Asia/Tehran"), OfflineAfter: offline,
		VersionName: version, VersionCode: myCode, DataDir: data, PhotoDir: filepath.Join(data, "photos"),
		TurnURLs: turnURLs, TurnSecret: turnSecret,
	}, st, mirror)
	code, err := srv.EnsureSetupCode()
	if err != nil {
		log.Fatalf("setup code: %v", err)
	}
	if code != "" {
		log.Printf("================================================")
		log.Printf("  SETUP CODE (enter it in the parent app): %s", code)
		log.Printf("================================================")
	}

	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()
	go srv.RunMonitor(ctx)
	if relay != nil {
		go relay.Serve(ctx)
	}
	if mirror != nil {
		go mirror.Run(ctx)
	}

	hs := &http.Server{
		Addr:              env("ABRAK_LISTEN", ":8443"),
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		ReadTimeout:       30 * time.Second,
		IdleTimeout:       120 * time.Second,
		// No WriteTimeout: the SSE event streams are long-lived.
		TLSConfig: &tls.Config{MinVersion: tls.VersionTLS12},
	}
	go func() {
		<-ctx.Done()
		sctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		hs.Shutdown(sctx)
	}()

	log.Printf("abrak-server %s listening on %s", version, hs.Addr)
	go func() {
		// Still running after a minute: this binary works.
		time.Sleep(time.Minute)
		selfupdate.Confirm(data)
		// After ten, make it the image's binary too (see Promote).
		time.Sleep(9 * time.Minute)
		if err := selfupdate.Promote(data, env("ABRAK_IMAGE_BIN", "/abrak-server")); err != nil {
			log.Printf("self-update: promote: %v", err)
		} else if selfupdate.IsInstalled(data) {
			log.Printf("self-update: %s is now the container's own binary", version)
		}
	}()
	if os.Getenv("ABRAK_INSECURE_HTTP") == "1" {
		log.Printf("WARNING: plain HTTP, for local testing only")
		err = hs.ListenAndServe()
	} else {
		certFile := env("ABRAK_TLS_CERT", filepath.Join(data, "tls", "server.crt"))
		keyFile := env("ABRAK_TLS_KEY", filepath.Join(data, "tls", "server.key"))
		if err := ensureTLS(filepath.Join(data, "tls"), certFile, keyFile); err != nil {
			log.Fatalf("TLS: %v", err)
		}
		err = hs.ListenAndServeTLS(certFile, keyFile)
	}
	if err != nil && !errors.Is(err, http.ErrServerClosed) {
		log.Fatal(err)
	}
}

// callRelay starts the built-in TURN relay for voice calls (internal/turn)
// unless ABRAK_TURN=off. It needs the public address (ABRAK_PUBLIC_IP) and
// UDP 3478 plus the relay ports (ABRAK_TURN_PORTS, default 49160-49200)
// forwarded to this container. The shared secret is kept in the data folder.
// ABRAK_TURN_URLS / ABRAK_TURN_SECRET still point calls at an outside relay.
func callRelay(data string) (urls []string, secret string, relay *turn.Server) {
	urls = splitList(os.Getenv("ABRAK_TURN_URLS"))
	secret = os.Getenv("ABRAK_TURN_SECRET")
	if len(urls) > 0 || os.Getenv("ABRAK_TURN") == "off" {
		return urls, secret, nil
	}
	var public net.IP
	for _, s := range splitList(os.Getenv("ABRAK_PUBLIC_IP")) {
		if ip := net.ParseIP(s).To4(); ip != nil {
			public = ip
			break
		}
	}
	if public == nil {
		log.Printf("call relay off: ABRAK_PUBLIC_IP has no IPv4 address")
		return nil, "", nil
	}
	if secret == "" {
		f := filepath.Join(data, "turn.secret")
		if b, err := os.ReadFile(f); err == nil && len(b) >= 16 {
			secret = string(b)
		} else {
			var r [24]byte
			rand.Read(r[:])
			secret = hex.EncodeToString(r[:])
			if err := os.WriteFile(f, []byte(secret), 0o600); err != nil {
				log.Printf("call relay: saving secret: %v", err)
			}
		}
	}
	lo, hi := 49160, 49200
	if p := os.Getenv("ABRAK_TURN_PORTS"); p != "" {
		if _, err := fmt.Sscanf(p, "%d-%d", &lo, &hi); err != nil || lo < 1024 || hi < lo || hi > 65535 {
			log.Printf("call relay: bad ABRAK_TURN_PORTS %q, using 49160-49200", p)
			lo, hi = 49160, 49200
		}
	}
	listen := env("ABRAK_TURN_LISTEN", ":3478")
	relay = &turn.Server{Realm: "abrak", Secret: secret, PublicIP: public, MinPort: lo, MaxPort: hi}
	if err := relay.Listen(listen); err != nil {
		log.Printf("call relay off: %v", err)
		return nil, "", nil
	}
	relay.Log()
	_, port, _ := net.SplitHostPort(listen)
	host := net.JoinHostPort(public.String(), port)
	return []string{"stun:" + host, "turn:" + host + "?transport=udp"}, secret, relay
}
