package turn

import (
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha1"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"log"
	"net"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	defaultLifetime    = 10 * time.Minute
	maxLifetime        = time.Hour
	permissionLifetime = 5 * time.Minute
	channelLifetime    = 10 * time.Minute
	maxAllocations     = 64
)

// Server relays UDP for authenticated clients.
type Server struct {
	Realm    string
	Secret   string // shared with whoever hands out credentials (api.iceServers)
	PublicIP net.IP // the address peers reach the relay ports at
	MinPort  int
	MaxPort  int
	// AllowPrivatePeers lets tests relay to 127.0.0.1; in production private
	// and local addresses are refused so the relay can't reach the home LAN.
	AllowPrivatePeers bool
	Now               func() time.Time

	conn  *net.UDPConn
	nonce string

	mu     sync.Mutex
	allocs map[string]*allocation // by client address
	byPort map[int]*allocation    // by relay port (relay-to-relay inside this server)
}

type allocation struct {
	s       *Server
	client  *net.UDPAddr
	relay   *net.UDPConn
	port    int
	key     []byte
	txID    [12]byte // the Allocate that made it (retransmits get the same answer)
	expires time.Time

	mu       sync.Mutex
	perms    map[string]time.Time // peer IP → expiry
	channels map[uint16]*channel  // number → peer
	byPeer   map[string]*channel  // peer "ip:port" → channel
}

type channel struct {
	num     uint16
	peer    *net.UDPAddr
	expires time.Time
}

func (s *Server) now() time.Time {
	if s.Now != nil {
		return s.Now()
	}
	return time.Now()
}

// Listen opens the UDP port; Serve then answers on it.
func (s *Server) Listen(addr string) error {
	ua, err := net.ResolveUDPAddr("udp", addr)
	if err != nil {
		return err
	}
	c, err := net.ListenUDP("udp", ua)
	if err != nil {
		return err
	}
	s.conn = c
	var n [8]byte
	rand.Read(n[:])
	s.nonce = hex.EncodeToString(n[:])
	s.allocs = map[string]*allocation{}
	s.byPort = map[int]*allocation{}
	if s.Realm == "" {
		s.Realm = "abrak"
	}
	return nil
}

// Addr is the listening address (tests use a random port).
func (s *Server) Addr() *net.UDPAddr { return s.conn.LocalAddr().(*net.UDPAddr) }

// Serve answers until ctx ends.
func (s *Server) Serve(ctx context.Context) {
	go func() {
		<-ctx.Done()
		s.conn.Close()
		s.mu.Lock()
		for _, a := range s.allocs {
			a.relay.Close()
		}
		s.mu.Unlock()
	}()
	go s.reap(ctx)
	buf := make([]byte, 65536)
	for {
		n, from, err := s.conn.ReadFromUDP(buf)
		if err != nil {
			if ctx.Err() != nil {
				return
			}
			continue
		}
		pkt := append([]byte(nil), buf[:n]...)
		s.handle(pkt, from)
	}
}

func (s *Server) reap(ctx context.Context) {
	t := time.NewTicker(30 * time.Second)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
			now := s.now()
			s.mu.Lock()
			for k, a := range s.allocs {
				if now.After(a.expires) {
					s.dropLocked(k, a)
				}
			}
			s.mu.Unlock()
		}
	}
}

func (s *Server) dropLocked(key string, a *allocation) {
	a.relay.Close()
	delete(s.allocs, key)
	delete(s.byPort, a.port)
}

func (s *Server) handle(pkt []byte, from *net.UDPAddr) {
	// ChannelData: first two bits 01.
	if len(pkt) >= 4 && pkt[0]&0xC0 == 0x40 {
		s.channelData(pkt, from)
		return
	}
	m, err := parse(pkt)
	if err != nil {
		return
	}
	switch {
	case m.method == methodBinding && m.class == classRequest:
		w := newMessage(methodBinding, classSuccess, m.txID).xorAddr(attrXorMappedAddress, from)
		s.send(w.fingerprint(), from)
	case m.method == methodSend && m.class == classIndication:
		s.sendIndication(m, from)
	case m.class == classRequest:
		switch m.method {
		case methodAllocate, methodRefresh, methodCreatePermission, methodChannelBind:
			s.authed(m, from)
		default:
			s.fail(m, from, 400, "Bad Request", nil)
		}
	}
}

func (s *Server) send(b []byte, to *net.UDPAddr) { s.conn.WriteToUDP(b, to) }

func (s *Server) fail(m *message, to *net.UDPAddr, code int, reason string, key []byte) {
	w := newMessage(m.method, classError, m.txID).errorCode(code, reason)
	if code == 401 || code == 438 {
		w.add(attrRealm, []byte(s.Realm)).add(attrNonce, []byte(s.nonce))
	}
	if key != nil {
		w.integrity(key)
	}
	s.send(w.fingerprint(), to)
}

// password is coturn's use-auth-secret scheme: base64(HMAC-SHA1(secret, user)).
func (s *Server) password(user string) string {
	mac := hmac.New(sha1.New, []byte(s.Secret))
	mac.Write([]byte(user))
	return base64.StdEncoding.EncodeToString(mac.Sum(nil))
}

// authed checks the long-term credentials, then runs the request.
func (s *Server) authed(m *message, from *net.UDPAddr) {
	user := string(m.get(attrUsername))
	if m.get(attrMessageIntegrity) == nil || user == "" {
		s.fail(m, from, 401, "Unauthorized", nil)
		return
	}
	if string(m.get(attrNonce)) != s.nonce {
		s.fail(m, from, 438, "Stale Nonce", nil)
		return
	}
	// "expiry:who" — refuse expired credentials.
	exp, err := strconv.ParseInt(strings.SplitN(user, ":", 2)[0], 10, 64)
	if err != nil || time.Unix(exp, 0).Before(s.now()) || s.Secret == "" {
		s.fail(m, from, 401, "Unauthorized", nil)
		return
	}
	key := longTermKey(user, s.Realm, s.password(user))
	if !checkIntegrity(m, key) {
		s.fail(m, from, 401, "Unauthorized", nil)
		return
	}
	switch m.method {
	case methodAllocate:
		s.allocate(m, from, key)
	case methodRefresh:
		s.refresh(m, from, key)
	case methodCreatePermission:
		s.createPermission(m, from, key)
	case methodChannelBind:
		s.channelBind(m, from, key)
	}
}

func (s *Server) lookup(from *net.UDPAddr) *allocation {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.allocs[from.String()]
}

func lifetime(m *message) time.Duration {
	d := defaultLifetime
	if v := m.get(attrLifetime); len(v) == 4 {
		d = time.Duration(binary.BigEndian.Uint32(v)) * time.Second
	}
	if d > maxLifetime {
		d = maxLifetime
	}
	return d
}

func (s *Server) allocate(m *message, from *net.UDPAddr, key []byte) {
	if a := s.lookup(from); a != nil {
		if a.txID == m.txID { // retransmission: same answer
			s.allocated(m, a, key)
		} else {
			s.fail(m, from, 437, "Allocation Mismatch", key)
		}
		return
	}
	if v := m.get(attrRequestedTransport); len(v) < 1 || v[0] != 17 {
		s.fail(m, from, 442, "Unsupported Transport Protocol", key)
		return
	}
	s.mu.Lock()
	if len(s.allocs) >= maxAllocations {
		s.mu.Unlock()
		s.fail(m, from, 486, "Allocation Quota Reached", key)
		return
	}
	var relay *net.UDPConn
	port := 0
	for p := s.MinPort; p <= s.MaxPort && relay == nil; p++ {
		if s.byPort[p] != nil {
			continue
		}
		c, err := net.ListenUDP("udp", &net.UDPAddr{Port: p})
		if err == nil {
			relay, port = c, p
		}
	}
	if relay == nil {
		s.mu.Unlock()
		s.fail(m, from, 508, "Insufficient Capacity", key)
		return
	}
	a := &allocation{
		s: s, client: from, relay: relay, port: port, key: key, txID: m.txID,
		expires: s.now().Add(lifetime(m)),
		perms:   map[string]time.Time{}, channels: map[uint16]*channel{}, byPeer: map[string]*channel{},
	}
	s.allocs[from.String()] = a
	s.byPort[port] = a
	s.mu.Unlock()
	go a.readRelay()
	s.allocated(m, a, key)
}

func (s *Server) allocated(m *message, a *allocation, key []byte) {
	life := a.expires.Sub(s.now())
	w := newMessage(methodAllocate, classSuccess, m.txID).
		xorAddr(attrXorRelayedAddress, &net.UDPAddr{IP: s.PublicIP, Port: a.port}).
		xorAddr(attrXorMappedAddress, a.client).
		u32(attrLifetime, uint32(life/time.Second)).
		add(attrSoftware, []byte("abrak")).
		integrity(key)
	s.send(w.fingerprint(), a.client)
}

func (s *Server) refresh(m *message, from *net.UDPAddr, key []byte) {
	a := s.lookup(from)
	if a == nil {
		s.fail(m, from, 437, "Allocation Mismatch", key)
		return
	}
	d := lifetime(m)
	s.mu.Lock()
	if d == 0 {
		s.dropLocked(from.String(), a)
	} else {
		a.expires = s.now().Add(d)
	}
	s.mu.Unlock()
	w := newMessage(methodRefresh, classSuccess, m.txID).u32(attrLifetime, uint32(d/time.Second)).integrity(key)
	s.send(w.fingerprint(), from)
}

// peerOK refuses private, loopback and other non-public addresses.
func (s *Server) peerOK(ip net.IP) bool {
	if s.AllowPrivatePeers {
		return true
	}
	return ip.IsGlobalUnicast() && !ip.IsPrivate()
}

func (s *Server) createPermission(m *message, from *net.UDPAddr, key []byte) {
	a := s.lookup(from)
	if a == nil {
		s.fail(m, from, 437, "Allocation Mismatch", key)
		return
	}
	peers := m.all(attrXorPeerAddress)
	if len(peers) == 0 {
		s.fail(m, from, 400, "Bad Request", key)
		return
	}
	var ips []net.IP
	for _, v := range peers {
		p := parseXorAddress(v)
		if p == nil {
			s.fail(m, from, 440, "Address Family not Supported", key)
			return
		}
		if !s.peerOK(p.IP) {
			s.fail(m, from, 403, "Forbidden", key)
			return
		}
		ips = append(ips, p.IP)
	}
	a.mu.Lock()
	for _, ip := range ips {
		a.perms[ip.String()] = s.now().Add(permissionLifetime)
	}
	a.mu.Unlock()
	s.send(newMessage(methodCreatePermission, classSuccess, m.txID).integrity(key).fingerprint(), from)
}

func (s *Server) channelBind(m *message, from *net.UDPAddr, key []byte) {
	a := s.lookup(from)
	if a == nil {
		s.fail(m, from, 437, "Allocation Mismatch", key)
		return
	}
	cn := m.get(attrChannelNumber)
	peer := parseXorAddress(m.get(attrXorPeerAddress))
	if len(cn) != 4 || peer == nil {
		s.fail(m, from, 400, "Bad Request", key)
		return
	}
	num := binary.BigEndian.Uint16(cn)
	if num < 0x4000 || num > 0x7FFE || !s.peerOK(peer.IP) {
		s.fail(m, from, 400, "Bad Request", key)
		return
	}
	a.mu.Lock()
	if c := a.channels[num]; c != nil && c.peer.String() != peer.String() {
		a.mu.Unlock()
		s.fail(m, from, 400, "Bad Request", key)
		return
	}
	if c := a.byPeer[peer.String()]; c != nil && c.num != num {
		a.mu.Unlock()
		s.fail(m, from, 400, "Bad Request", key)
		return
	}
	c := &channel{num: num, peer: peer, expires: s.now().Add(channelLifetime)}
	a.channels[num] = c
	a.byPeer[peer.String()] = c
	a.perms[peer.IP.String()] = s.now().Add(permissionLifetime)
	a.mu.Unlock()
	s.send(newMessage(methodChannelBind, classSuccess, m.txID).integrity(key).fingerprint(), from)
}

func (a *allocation) permitted(ip net.IP) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	exp, ok := a.perms[ip.String()]
	return ok && a.s.now().Before(exp)
}

// sendIndication: client → peer, wrapped in STUN.
func (s *Server) sendIndication(m *message, from *net.UDPAddr) {
	a := s.lookup(from)
	peer := parseXorAddress(m.get(attrXorPeerAddress))
	data := m.get(attrData)
	if a == nil || peer == nil || data == nil || !a.permitted(peer.IP) {
		return
	}
	a.toPeer(data, peer)
}

// channelData: client → peer over a bound channel.
func (s *Server) channelData(pkt []byte, from *net.UDPAddr) {
	a := s.lookup(from)
	if a == nil {
		return
	}
	num := binary.BigEndian.Uint16(pkt[0:])
	n := int(binary.BigEndian.Uint16(pkt[2:]))
	if 4+n > len(pkt) {
		return
	}
	a.mu.Lock()
	c := a.channels[num]
	a.mu.Unlock()
	if c == nil {
		return
	}
	a.toPeer(pkt[4:4+n], c.peer)
}

// toPeer sends from the relay port. A peer that is another relay port of
// this server is delivered inside, without going out and back through NAT.
func (a *allocation) toPeer(data []byte, peer *net.UDPAddr) {
	s := a.s
	if peer.IP.Equal(s.PublicIP) {
		s.mu.Lock()
		other := s.byPort[peer.Port]
		s.mu.Unlock()
		if other != nil {
			other.fromPeer(data, &net.UDPAddr{IP: s.PublicIP, Port: a.port})
			return
		}
	}
	a.relay.WriteToUDP(data, peer)
}

func (a *allocation) readRelay() {
	buf := make([]byte, 65536)
	for {
		n, from, err := a.relay.ReadFromUDP(buf)
		if err != nil {
			return
		}
		a.fromPeer(append([]byte(nil), buf[:n]...), from)
	}
}

// fromPeer: peer → client, as ChannelData when bound, else a Data indication.
func (a *allocation) fromPeer(data []byte, peer *net.UDPAddr) {
	if !a.permitted(peer.IP) {
		return
	}
	a.mu.Lock()
	c := a.byPeer[peer.String()]
	a.mu.Unlock()
	if c != nil {
		out := make([]byte, 4+len(data), 4+len(data)+3)
		binary.BigEndian.PutUint16(out[0:], c.num)
		binary.BigEndian.PutUint16(out[2:], uint16(len(data)))
		copy(out[4:], data)
		a.s.send(out, a.client)
		return
	}
	var tx [12]byte
	rand.Read(tx[:])
	w := newMessage(methodData, classIndication, tx).xorAddr(attrXorPeerAddress, peer).add(attrData, data)
	a.s.send(w.bytes(), a.client)
}

// Log prints what the relay listens on.
func (s *Server) Log() {
	log.Printf("call relay (TURN) on udp %s, relay ports %d-%d, public %s", s.conn.LocalAddr(), s.MinPort, s.MaxPort, s.PublicIP)
}
