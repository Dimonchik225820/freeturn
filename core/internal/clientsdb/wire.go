package clientsdb

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"strings"
	"time"
)

const (
	ModeUnset   byte = 0
	ModeUDP     byte = 1
	ModeTCP     byte = 2
	ModeTCPBond byte = 3
	// ModeQuery - запрос профиля подписки без сессии: сервер отвечает профилем (или отказом) и закрывает соединение.
	ModeQuery byte = 4

	// idVersionAck - клиент ждёт подтверждения ID (ответ - один байт idAck).
	idVersionAck byte = 2
	// idVersionProfile - запись несёт HWID, а ответ сервера - профиль подписки или причину отказа.
	idVersionProfile byte = 3

	idAck byte = 0x06
	idNak byte = 0x15

	idReadTimeout = 5 * time.Second
	// nakLinger - сколько сервер после отказа повторяет NAK на ретрансмиты ID-записи: иначе
	// потеря единственного NAK выглядела бы для клиента как «сервер устарел».
	nakLinger = 2 * time.Second

	maxIDLen   = 255
	maxHWIDLen = 64
	// maxRecordLen: [len][id][mode][ver][hwidLen][hwid].
	maxRecordLen = 1 + maxIDLen + 1 + 1 + 1 + maxHWIDLen
)

// ErrNoIDAck - сервер не подтвердил Client ID: он старше протокола подтверждения или
// канал теряет всё подряд.
var ErrNoIDAck = errors.New("clientsdb: server did not acknowledge client ID (server outdated?)")

// Hello - то, чем клиент представляется серверу в начале сессии.
type Hello struct {
	ID   string
	Mode byte
	// HWID - идентификатор устройства (см. HashHWID); пустой для клиентов без поддержки.
	HWID string
}

// HashHWID превращает сырой идентификатор устройства в непрозрачный токен для сервера:
// администратор видит только хеш, а не Android ID и подобное. Пустой вход даёт пустой HWID.
func HashHWID(raw string) string {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return ""
	}
	sum := sha256.Sum256([]byte("freeturn-hwid-v1\x00" + raw))
	return hex.EncodeToString(sum[:16])
}

// ValidHWID сообщает, пригоден ли HWID для передачи: 1..64 символа [0-9A-Za-z_-].
func ValidHWID(s string) bool {
	if s == "" || len(s) > maxHWIDLen {
		return false
	}
	for i := 0; i < len(s); i++ {
		c := s[i]
		switch {
		case c >= '0' && c <= '9', c >= 'a' && c <= 'z', c >= 'A' && c <= 'Z', c == '_', c == '-':
		default:
			return false
		}
	}
	return true
}

// Reason - причина отказа в доступе; значения входят в протокол и не меняются.
type Reason byte

const (
	ReasonUnauthorized     Reason = 1
	ReasonDisabled         Reason = 2
	ReasonExpired          Reason = 3
	ReasonTrafficExhausted Reason = 4
	ReasonDeviceLimit      Reason = 5
	ReasonHWIDRequired     Reason = 6
)

// String возвращает стабильный машинный код причины (используется в API и JSON клиента).
func (r Reason) String() string {
	switch r {
	case ReasonUnauthorized:
		return "unauthorized"
	case ReasonDisabled:
		return "disabled"
	case ReasonExpired:
		return "expired"
	case ReasonTrafficExhausted:
		return "traffic_exhausted"
	case ReasonDeviceLimit:
		return "device_limit"
	case ReasonHWIDRequired:
		return "hwid_required"
	default:
		return "unknown"
	}
}

// Profile - сведения о подписке клиента; сервер присылает их в подтверждении сессии.
type Profile struct {
	Name string `json:"name,omitempty"`
	// ExpiresAt - unix-время окончания подписки, 0 - бессрочно.
	ExpiresAt int64 `json:"expires_at,omitempty"`
	// TrafficLimit - лимит за окно учёта в байтах, 0 - без лимита.
	TrafficLimit uint64 `json:"traffic_limit,omitempty"`
	TrafficUsed  uint64 `json:"traffic_used"`
	// ResetAt - unix-время ближайшего обнуления счётчика трафика, 0 - не сбрасывается.
	ResetAt       int64 `json:"reset_at,omitempty"`
	MaxDevices    int   `json:"max_devices,omitempty"`
	ActiveDevices int   `json:"active_devices"`
	// ServerTime позволяет клиенту считать остаток срока без оглядки на часы телефона.
	ServerTime int64 `json:"server_time"`
}

// Denial - отказ в доступе с причиной; клиент получает его по протоколу.
type Denial struct {
	Reason  Reason
	Profile *Profile
}

func (d *Denial) Error() string {
	return "access denied: " + d.Reason.String()
}

// AsDenial извлекает отказ сервера из цепочки ошибок.
func AsDenial(err error) (*Denial, bool) {
	var d *Denial
	if errors.As(err, &d) {
		return d, true
	}
	return nil, false
}

// AccessObserver получает от клиентских релеев сведения о подписке и отказах сервера.
// Методы вызываются из разных горутин и должны быть идемпотентны.
type AccessObserver interface {
	OnProfile(*Profile)
	OnDenied(*Denial)
}

// Report передаёт результат рукопожатия наблюдателю; nil-наблюдатель допустим.
func Report(o AccessObserver, profile *Profile, err error) {
	if o == nil {
		return
	}
	if denial, ok := AsDenial(err); ok {
		o.OnDenied(denial)
		return
	}
	if err == nil && profile != nil {
		o.OnProfile(profile)
	}
}

func parseProfile(b []byte) *Profile {
	if len(b) == 0 {
		return nil
	}
	var p Profile
	if err := json.Unmarshal(b, &p); err != nil {
		return nil
	}
	return &p
}

func encodeProfile(p *Profile) []byte {
	if p == nil {
		return nil
	}
	b, err := json.Marshal(p)
	if err != nil {
		return nil
	}
	return b
}

func helloRecord(h Hello) []byte {
	id := []byte(h.ID)
	if len(id) > maxIDLen {
		id = id[:maxIDLen]
	}
	hwid := []byte(h.HWID)
	if len(hwid) > maxHWIDLen {
		hwid = hwid[:maxHWIDLen]
	}
	buf := make([]byte, 0, 1+len(id)+3+len(hwid))
	buf = append(buf, byte(len(id))) //nolint:gosec // len(id) усечён до ≤255 выше
	buf = append(buf, id...)
	buf = append(buf, h.Mode, idVersionProfile, byte(len(hwid))) //nolint:gosec // len(hwid) усечён до ≤64 выше
	return append(buf, hwid...)
}

// idRetransmit - таймеры повтора ID (RFC 6347 §4.2.4: старт 1 с, удвоение).
var idRetransmit = []time.Duration{time.Second, 2 * time.Second, 4 * time.Second}

// WriteClientID представляется серверу и ждёт ответа. Возвращает профиль подписки (nil, если сервер
// его не прислал) либо *Denial, если сервер отказал с причиной.
func WriteClientID(ctx context.Context, conn net.Conn, h Hello) (*Profile, error) {
	defer func() { _ = conn.SetReadDeadline(time.Time{}) }()
	stopCancel := context.AfterFunc(ctx, func() { _ = conn.SetReadDeadline(time.Unix(1, 0)) })
	defer stopCancel()

	rec := helloRecord(h)
	var buf [2048]byte
	for _, wait := range idRetransmit {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
		if _, err := conn.Write(rec); err != nil {
			return nil, fmt.Errorf("send client ID: %w", err)
		}
		if err := conn.SetReadDeadline(time.Now().Add(wait)); err != nil {
			return nil, fmt.Errorf("client ID deadline: %w", err)
		}
		for {
			n, err := conn.Read(buf[:])
			if err == nil {
				if profile, denial, ok := parseReply(buf[:n]); ok {
					if denial != nil {
						return nil, denial
					}
					return profile, nil
				}
				continue
			}
			if ctx.Err() != nil {
				return nil, ctx.Err()
			}
			var ne net.Error
			if !errors.As(err, &ne) || !ne.Timeout() {
				return nil, fmt.Errorf("await client ID ack: %w", err)
			}
			break
		}
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
	}
	return nil, ErrNoIDAck
}

// parseReply разбирает ответ сервера; ok=false - датаграмма не относится к рукопожатию.
func parseReply(b []byte) (profile *Profile, denial *Denial, ok bool) {
	if len(b) == 0 {
		return nil, nil, false
	}
	switch b[0] {
	case idAck:
		return parseProfile(b[1:]), nil, true
	case idNak:
		if len(b) < 2 {
			return nil, nil, false
		}
		return nil, &Denial{Reason: Reason(b[1]), Profile: parseProfile(b[2:])}, true
	default:
		return nil, nil, false
	}
}

type helloFrame struct {
	Hello
	ver byte
	raw []byte
}

func readHello(conn net.Conn) (helloFrame, error) {
	_ = conn.SetReadDeadline(time.Now().Add(idReadTimeout))
	defer func() { _ = conn.SetReadDeadline(time.Time{}) }()

	buf := make([]byte, maxRecordLen+1)
	n, err := conn.Read(buf)
	if err != nil {
		return helloFrame{}, err
	}
	if n == 0 {
		return helloFrame{}, io.ErrUnexpectedEOF
	}
	l := int(buf[0])
	if n < 1+l {
		return helloFrame{}, io.ErrUnexpectedEOF
	}
	f := helloFrame{Hello: Hello{ID: string(buf[1 : 1+l])}, raw: append([]byte(nil), buf[:n]...)}
	if n > 1+l {
		f.Mode = buf[1+l]
	}
	if n > 2+l {
		f.ver = buf[2+l]
	}
	if f.ver >= idVersionProfile && n > 3+l {
		hl := int(buf[3+l])
		if hl > maxHWIDLen || n < 4+l+hl {
			return helloFrame{}, io.ErrUnexpectedEOF
		}
		f.HWID = string(buf[4+l : 4+l+hl])
		if f.HWID != "" && !ValidHWID(f.HWID) {
			return helloFrame{}, errors.New("clientsdb: malformed HWID")
		}
	}
	return f, nil
}

// AcceptClientID читает представление клиента и спрашивает authorize. Успех - ответ
// «подтверждено» (с профилем, если authorize его вернул и клиент это понимает). Ошибка *Denial
// уходит клиенту как NAK с причиной, любая другая ошибка - молчаливое закрытие, как раньше.
func AcceptClientID(conn net.Conn, authorize func(Hello) (*Profile, error)) (Hello, net.Conn, error) {
	f, err := readHello(conn)
	if err != nil {
		return Hello{}, nil, err
	}
	profile, err := authorize(f.Hello)
	if err != nil {
		var denial *Denial
		if f.ver >= idVersionProfile && errors.As(err, &denial) {
			rejectWithNak(conn, f.raw, denial)
		}
		return f.Hello, nil, err
	}
	if f.ver < idVersionAck {
		return f.Hello, conn, nil
	}
	ack := []byte{idAck}
	if f.ver >= idVersionProfile {
		ack = append(ack, encodeProfile(profile)...)
	}
	if _, err := conn.Write(ack); err != nil {
		return f.Hello, nil, fmt.Errorf("ack client ID: %w", err)
	}
	return f.Hello, &ackedConn{Conn: conn, rec: f.raw, ack: ack}, nil
}

// rejectWithNak отправляет отказ и ещё nakLinger повторяет его на ретрансмиты записи клиента.
func rejectWithNak(conn net.Conn, rec []byte, denial *Denial) {
	nak := append([]byte{idNak, byte(denial.Reason)}, encodeProfile(denial.Profile)...)
	if _, err := conn.Write(nak); err != nil {
		return
	}
	_ = conn.SetReadDeadline(time.Now().Add(nakLinger))
	defer func() { _ = conn.SetReadDeadline(time.Time{}) }()
	buf := make([]byte, maxRecordLen+1)
	for {
		n, err := conn.Read(buf)
		if err != nil {
			return
		}
		if bytes.Equal(buf[:n], rec) {
			if _, err = conn.Write(nak); err != nil {
				return
			}
		}
	}
}

type ackedConn struct {
	net.Conn
	rec []byte
	ack []byte
}

func (c *ackedConn) Read(b []byte) (int, error) {
	for {
		n, err := c.Conn.Read(b)
		if err != nil || !bytes.Equal(b[:n], c.rec) {
			return n, err
		}
		if _, err := c.Write(c.ack); err != nil {
			return 0, err
		}
	}
}
