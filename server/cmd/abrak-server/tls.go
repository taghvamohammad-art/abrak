package main

import (
	"errors"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"strings"

	"github.com/taghvamohammad-art/abrak/server/internal/pki"
)

// ensureTLS creates a private CA and a server certificate on first start when
// none exist, using ABRAK_PUBLIC_IP (comma-separated IPs) and optional
// ABRAK_PUBLIC_DNS. It logs the CA pin that goes into discovery.json.
func ensureTLS(dir, certFile, keyFile string) error {
	_, cerr := os.Stat(certFile)
	_, kerr := os.Stat(keyFile)
	if cerr == nil && kerr == nil {
		if pin, err := pki.PinFile(filepath.Join(dir, "ca", "ca.crt")); err == nil {
			log.Printf("TLS CA pin: %s", pin)
		}
		return nil
	}
	ips := splitList(os.Getenv("ABRAK_PUBLIC_IP"))
	dns := splitList(os.Getenv("ABRAK_PUBLIC_DNS"))
	if len(ips) == 0 && len(dns) == 0 {
		return errors.New("no certificate found; set ABRAK_PUBLIC_IP so one can be created, or provide ABRAK_TLS_CERT/ABRAK_TLS_KEY")
	}
	caDir := filepath.Join(dir, "ca")
	if _, err := os.Stat(filepath.Join(caDir, "ca.crt")); err != nil {
		if _, err := pki.CreateCA(caDir, "Abrak Private CA"); err != nil {
			return fmt.Errorf("create CA: %w", err)
		}
		log.Printf("created private CA in %s — BACK IT UP", caDir)
	}
	if err := pki.CreateServerCert(caDir, filepath.Dir(certFile), ips, dns); err != nil {
		return err
	}
	pin, err := pki.PinFile(filepath.Join(caDir, "ca.crt"))
	if err != nil {
		return err
	}
	log.Printf("created server certificate for %v %v", ips, dns)
	log.Printf("TLS CA pin (put it in discovery.json): %s", pin)
	return nil
}

func splitList(s string) []string {
	var out []string
	for _, p := range strings.Split(s, ",") {
		if p = strings.TrimSpace(p); p != "" {
			out = append(out, p)
		}
	}
	return out
}
