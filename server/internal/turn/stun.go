// Package turn is a small TURN relay (RFC 5766 over UDP) built into the
// abrak server, so voice calls that can't connect directly need no extra
// program. It does what WebRTC needs: STUN binding, Allocate, Refresh,
// CreatePermission, ChannelBind, Send/Data indications and ChannelData,
// with coturn-style time-limited credentials ("use-auth-secret").
package turn

import (
	"crypto/hmac"
	"crypto/md5"
	"crypto/sha1"
	"encoding/binary"
	"errors"
	"hash/crc32"
	"net"
)

const (
	magicCookie = 0x2112A442
	headerLen   = 20

	// Methods (class bits added by the helpers below).
	methodBinding          = 0x001
	methodAllocate         = 0x003
	methodRefresh          = 0x004
	methodSend             = 0x006
	methodData             = 0x007
	methodCreatePermission = 0x008
	methodChannelBind      = 0x009

	classRequest    = 0x000
	classIndication = 0x010
	classSuccess    = 0x100
	classError      = 0x110

	attrMappedAddress      = 0x0001
	attrUsername           = 0x0006
	attrMessageIntegrity   = 0x0008
	attrErrorCode          = 0x0009
	attrChannelNumber      = 0x000C
	attrLifetime           = 0x000D
	attrXorPeerAddress     = 0x0012
	attrData               = 0x0013
	attrRealm              = 0x0014
	attrNonce              = 0x0015
	attrXorRelayedAddress  = 0x0016
	attrRequestedTransport = 0x0019
	attrXorMappedAddress   = 0x0020
	attrSoftware           = 0x8022
	attrFingerprint        = 0x8028

	fingerprintXor = 0x5354554e
)

// msgType joins a method and a class into the 14-bit STUN type.
func msgType(method, class uint16) uint16 {
	return (method & 0x000F) | ((method & 0x0070) << 1) | ((method & 0x0F80) << 2) | class
}

func splitType(t uint16) (method, class uint16) {
	class = t & 0x0110
	method = (t & 0x000F) | ((t & 0x00E0) >> 1) | ((t & 0x3E00) >> 2)
	return
}

type attr struct {
	typ uint16
	val []byte
	off int // offset of the attribute header in the message
}

type message struct {
	method, class uint16
	txID          [12]byte
	attrs         []attr
	raw           []byte
}

func (m *message) get(t uint16) []byte {
	for _, a := range m.attrs {
		if a.typ == t {
			return a.val
		}
	}
	return nil
}

func (m *message) all(t uint16) [][]byte {
	var out [][]byte
	for _, a := range m.attrs {
		if a.typ == t {
			out = append(out, a.val)
		}
	}
	return out
}

var errNotSTUN = errors.New("not a STUN message")

// isSTUN: first two bits zero and the magic cookie in place.
func isSTUN(b []byte) bool {
	return len(b) >= headerLen && b[0]&0xC0 == 0 && binary.BigEndian.Uint32(b[4:8]) == magicCookie
}

func parse(b []byte) (*message, error) {
	if !isSTUN(b) {
		return nil, errNotSTUN
	}
	n := int(binary.BigEndian.Uint16(b[2:4]))
	if n%4 != 0 || headerLen+n > len(b) {
		return nil, errors.New("bad length")
	}
	m := &message{raw: b[:headerLen+n]}
	m.method, m.class = splitType(binary.BigEndian.Uint16(b[0:2]))
	copy(m.txID[:], b[8:20])
	for p := headerLen; p+4 <= headerLen+n; {
		t := binary.BigEndian.Uint16(b[p:])
		l := int(binary.BigEndian.Uint16(b[p+2:]))
		if p+4+l > headerLen+n {
			return nil, errors.New("bad attribute")
		}
		m.attrs = append(m.attrs, attr{typ: t, val: b[p+4 : p+4+l], off: p})
		p += 4 + (l+3)&^3
	}
	return m, nil
}

// builder writes one message; integrity and fingerprint go last.
type builder struct{ b []byte }

func newMessage(method, class uint16, txID [12]byte) *builder {
	b := make([]byte, headerLen, 256)
	binary.BigEndian.PutUint16(b[0:], msgType(method, class))
	binary.BigEndian.PutUint32(b[4:], magicCookie)
	copy(b[8:], txID[:])
	return &builder{b: b}
}

func (w *builder) add(t uint16, v []byte) *builder {
	var h [4]byte
	binary.BigEndian.PutUint16(h[0:], t)
	binary.BigEndian.PutUint16(h[2:], uint16(len(v)))
	w.b = append(w.b, h[:]...)
	w.b = append(w.b, v...)
	for len(w.b)%4 != 0 {
		w.b = append(w.b, 0)
	}
	w.setLen(len(w.b) - headerLen)
	return w
}

func (w *builder) setLen(n int) { binary.BigEndian.PutUint16(w.b[2:], uint16(n)) }

func (w *builder) u32(t uint16, v uint32) *builder {
	var b [4]byte
	binary.BigEndian.PutUint32(b[:], v)
	return w.add(t, b[:])
}

func (w *builder) errorCode(code int, reason string) *builder {
	v := []byte{0, 0, byte(code / 100), byte(code % 100)}
	return w.add(attrErrorCode, append(v, reason...))
}

func (w *builder) xorAddr(t uint16, a *net.UDPAddr) *builder {
	return w.add(t, xorAddress(a))
}

// integrity appends MESSAGE-INTEGRITY with the long-term key.
func (w *builder) integrity(key []byte) *builder {
	w.setLen(len(w.b) - headerLen + 24)
	h := hmac.New(sha1.New, key)
	h.Write(w.b)
	return w.add(attrMessageIntegrity, h.Sum(nil))
}

func (w *builder) fingerprint() []byte {
	w.setLen(len(w.b) - headerLen + 8)
	crc := crc32.ChecksumIEEE(w.b) ^ fingerprintXor
	w.u32(attrFingerprint, crc)
	return w.b
}

func (w *builder) bytes() []byte { return w.b }

// longTermKey is MD5(username:realm:password) (RFC 5389 §15.4).
func longTermKey(user, realm, pass string) []byte {
	s := md5.Sum([]byte(user + ":" + realm + ":" + pass))
	return s[:]
}

// checkIntegrity verifies the request's MESSAGE-INTEGRITY with key.
func checkIntegrity(m *message, key []byte) bool {
	for _, a := range m.attrs {
		if a.typ != attrMessageIntegrity {
			continue
		}
		if len(a.val) != 20 {
			return false
		}
		head := make([]byte, a.off)
		copy(head, m.raw[:a.off])
		binary.BigEndian.PutUint16(head[2:], uint16(a.off-headerLen+24))
		h := hmac.New(sha1.New, key)
		h.Write(head)
		return hmac.Equal(h.Sum(nil), a.val)
	}
	return false
}

func xorAddress(a *net.UDPAddr) []byte {
	ip4 := a.IP.To4()
	v := make([]byte, 8)
	v[1] = 1 // IPv4
	binary.BigEndian.PutUint16(v[2:], uint16(a.Port)^uint16(magicCookie>>16))
	var c [4]byte
	binary.BigEndian.PutUint32(c[:], magicCookie)
	for i := 0; i < 4; i++ {
		v[4+i] = ip4[i] ^ c[i]
	}
	return v
}

// parseXorAddress decodes an IPv4 XOR-*-ADDRESS; nil for anything else.
func parseXorAddress(v []byte) *net.UDPAddr {
	if len(v) != 8 || v[1] != 1 {
		return nil
	}
	var c [4]byte
	binary.BigEndian.PutUint32(c[:], magicCookie)
	ip := make(net.IP, 4)
	for i := 0; i < 4; i++ {
		ip[i] = v[4+i] ^ c[i]
	}
	port := binary.BigEndian.Uint16(v[2:]) ^ uint16(magicCookie>>16)
	return &net.UDPAddr{IP: ip, Port: int(port)}
}
