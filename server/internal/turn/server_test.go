package turn

import (
	"bytes"
	"context"
	"crypto/hmac"
	"crypto/sha1"
	"encoding/base64"
	"encoding/binary"
	"fmt"
	"net"
	"testing"
	"time"
)

type client struct {
	t     *testing.T
	c     *net.UDPConn
	srv   *net.UDPAddr
	user  string
	pass  string
	realm string
	nonce string
	tx    byte
}

func newServer(t *testing.T) (*Server, string) {
	s := &Server{Secret: "s3cret", PublicIP: net.IPv4(127, 0, 0, 1), MinPort: 41000, MaxPort: 41100, AllowPrivatePeers: true}
	if err := s.Listen("127.0.0.1:0"); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	t.Cleanup(cancel)
	go s.Serve(ctx)
	return s, s.Addr().String()
}

func newClient(t *testing.T, srv string, secret string) *client {
	c, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { c.Close() })
	sa, _ := net.ResolveUDPAddr("udp", srv)
	user := fmt.Sprintf("%d:test", time.Now().Add(time.Hour).Unix())
	mac := hmac.New(sha1.New, []byte(secret))
	mac.Write([]byte(user))
	return &client{t: t, c: c, srv: sa, user: user, pass: base64.StdEncoding.EncodeToString(mac.Sum(nil))}
}

func (c *client) txID() [12]byte {
	c.tx++
	var id [12]byte
	id[0] = c.tx
	return id
}

func (c *client) read() []byte {
	c.t.Helper()
	buf := make([]byte, 2048)
	c.c.SetReadDeadline(time.Now().Add(2 * time.Second))
	n, _, err := c.c.ReadFromUDP(buf)
	if err != nil {
		c.t.Fatalf("read: %v", err)
	}
	return buf[:n]
}

func (c *client) roundTrip(w *builder) *message {
	c.t.Helper()
	c.c.WriteToUDP(w.bytes(), c.srv)
	m, err := parse(c.read())
	if err != nil {
		c.t.Fatal(err)
	}
	return m
}

func errCode(m *message) int {
	v := m.get(attrErrorCode)
	if len(v) < 4 {
		return 0
	}
	return int(v[2])*100 + int(v[3])
}

// signed adds the credentials and integrity, like a TURN client does.
func (c *client) signed(method uint16, attrs func(*builder)) *message {
	w := newMessage(method, classRequest, c.txID())
	if attrs != nil {
		attrs(w)
	}
	w.add(attrUsername, []byte(c.user)).add(attrRealm, []byte(c.realm)).add(attrNonce, []byte(c.nonce))
	w.integrity(longTermKey(c.user, c.realm, c.pass))
	w.fingerprint()
	return c.roundTrip(w)
}

func (c *client) allocate() *net.UDPAddr {
	c.t.Helper()
	m := c.roundTrip(newMessage(methodAllocate, classRequest, c.txID()).add(attrRequestedTransport, []byte{17, 0, 0, 0}))
	if m.class != classError || errCode(m) != 401 {
		c.t.Fatalf("want 401, got class %x code %d", m.class, errCode(m))
	}
	c.realm, c.nonce = string(m.get(attrRealm)), string(m.get(attrNonce))
	m = c.signed(methodAllocate, func(w *builder) { w.add(attrRequestedTransport, []byte{17, 0, 0, 0}) })
	if m.class != classSuccess {
		c.t.Fatalf("allocate failed: %d", errCode(m))
	}
	if !checkIntegrity(m, longTermKey(c.user, c.realm, c.pass)) {
		c.t.Fatal("response integrity")
	}
	return parseXorAddress(m.get(attrXorRelayedAddress))
}

func (c *client) permit(peer *net.UDPAddr) {
	c.t.Helper()
	m := c.signed(methodCreatePermission, func(w *builder) { w.xorAddr(attrXorPeerAddress, peer) })
	if m.class != classSuccess {
		c.t.Fatalf("permission failed: %d", errCode(m))
	}
}

func TestBindingAndBadPassword(t *testing.T) {
	_, addr := newServer(t)
	c := newClient(t, addr, "s3cret")
	m := c.roundTrip(newMessage(methodBinding, classRequest, c.txID()))
	got := parseXorAddress(m.get(attrXorMappedAddress))
	if m.class != classSuccess || got.Port != c.c.LocalAddr().(*net.UDPAddr).Port {
		t.Fatalf("binding %+v %v", m, got)
	}
	bad := newClient(t, addr, "wrong")
	bad.realm, bad.nonce = "abrak", "x"
	if m := bad.signed(methodAllocate, func(w *builder) { w.add(attrRequestedTransport, []byte{17, 0, 0, 0}) }); errCode(m) != 438 {
		t.Fatalf("stale nonce: %d", errCode(m))
	}
	m = bad.roundTrip(newMessage(methodAllocate, classRequest, bad.txID()).add(attrRequestedTransport, []byte{17, 0, 0, 0}))
	bad.nonce = string(m.get(attrNonce))
	if m := bad.signed(methodAllocate, func(w *builder) { w.add(attrRequestedTransport, []byte{17, 0, 0, 0}) }); errCode(m) != 401 {
		t.Fatalf("wrong password: %d", errCode(m))
	}
}

// A client relays to a plain peer both ways: Send/Data indications, then a channel.
func TestRelayToPeer(t *testing.T) {
	_, addr := newServer(t)
	c := newClient(t, addr, "s3cret")
	relayed := c.allocate()

	peer, _ := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	defer peer.Close()
	pa := peer.LocalAddr().(*net.UDPAddr)

	// No permission yet: nothing gets through.
	peer.WriteToUDP([]byte("early"), relayed)
	time.Sleep(100 * time.Millisecond)
	c.permit(pa)

	w := newMessage(methodSend, classIndication, c.txID()).xorAddr(attrXorPeerAddress, pa).add(attrData, []byte("hello peer"))
	c.c.WriteToUDP(w.bytes(), c.srv)
	buf := make([]byte, 100)
	peer.SetReadDeadline(time.Now().Add(2 * time.Second))
	n, from, err := peer.ReadFromUDP(buf)
	if err != nil || string(buf[:n]) != "hello peer" || from.Port != relayed.Port {
		t.Fatalf("peer got %q from %v (%v)", buf[:n], from, err)
	}

	peer.WriteToUDP([]byte("hello client"), relayed)
	m, err := parse(c.read())
	if err != nil || m.method != methodData || string(m.get(attrData)) != "hello client" {
		t.Fatalf("data indication %+v %v", m, err)
	}

	// Channel 0x4001 both ways.
	if m := c.signed(methodChannelBind, func(w *builder) {
		w.u32(attrChannelNumber, 0x4001<<16).xorAddr(attrXorPeerAddress, pa)
	}); m.class != classSuccess {
		t.Fatalf("channel bind: %d", errCode(m))
	}
	cd := []byte{0x40, 0x01, 0, 3, 'a', 'b', 'c'}
	c.c.WriteToUDP(cd, c.srv)
	n, _, err = peer.ReadFromUDP(buf)
	if err != nil || string(buf[:n]) != "abc" {
		t.Fatalf("channel to peer %q %v", buf[:n], err)
	}
	peer.WriteToUDP([]byte("xyz"), relayed)
	got := c.read()
	if binary.BigEndian.Uint16(got) != 0x4001 || !bytes.Equal(got[4:7], []byte("xyz")) {
		t.Fatalf("channel to client % x", got)
	}
}

// Both phones on the relay: delivered inside the server.
func TestRelayToRelay(t *testing.T) {
	_, addr := newServer(t)
	a := newClient(t, addr, "s3cret")
	b := newClient(t, addr, "s3cret")
	ra, rb := a.allocate(), b.allocate()
	a.permit(rb)
	b.permit(ra)
	w := newMessage(methodSend, classIndication, a.txID()).xorAddr(attrXorPeerAddress, rb).add(attrData, []byte("via relay"))
	a.c.WriteToUDP(w.bytes(), a.srv)
	m, err := parse(b.read())
	if err != nil || string(m.get(attrData)) != "via relay" || parseXorAddress(m.get(attrXorPeerAddress)).Port != ra.Port {
		t.Fatalf("relay to relay %+v %v", m, err)
	}
}

func TestPrivatePeersRefused(t *testing.T) {
	s := &Server{PublicIP: net.IPv4(1, 2, 3, 4)}
	for _, ip := range []string{"192.168.1.5", "10.0.0.1", "172.17.0.4", "127.0.0.1", "169.254.1.1"} {
		if s.peerOK(net.ParseIP(ip)) {
			t.Errorf("%s allowed", ip)
		}
	}
	if !s.peerOK(net.ParseIP("5.6.7.8")) {
		t.Error("public refused")
	}
}
