package access

import (
	"context"
	"net"
	"sync"
	"sync/atomic"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
)

// Session - допущенная сессия клиента. Считает трафик, учитывает устройство и может быть
// принудительно завершена менеджером.
type Session struct {
	m   *Manager
	st  *clientState
	key string

	created    time.Time
	lastActive atomic.Int64 // unix-наносекунды последнего трафика

	mu     sync.Mutex
	cancel context.CancelCauseFunc
	denial *clientsdb.Denial
}

func newSession(m *Manager, st *clientState, key string, now time.Time) *Session {
	s := &Session{m: m, st: st, key: key, created: now}
	s.lastActive.Store(now.UnixNano())
	return s
}

// Context возвращает дочерний контекст, отменяемый при отзыве доступа. Причина отмены -
// *clientsdb.Denial (context.Cause).
func (s *Session) Context(parent context.Context) context.Context {
	ctx, cancel := context.WithCancelCause(parent)
	s.mu.Lock()
	defer s.mu.Unlock()
	s.cancel = cancel
	if s.denial != nil {
		cancel(s.denial)
	}
	return ctx
}

// Conn оборачивает соединение клиента: весь трафик в обе стороны идёт в счётчик клиента.
func (s *Session) Conn(c net.Conn) net.Conn {
	return &meteredConn{Conn: c, s: s}
}

// Profile возвращает актуальный профиль подписки клиента.
func (s *Session) Profile() *clientsdb.Profile {
	p, _ := s.m.Profile(s.st.id)
	return p
}

// ClientID возвращает ID клиента сессии.
func (s *Session) ClientID() string { return s.st.id }

// Close освобождает слот устройства и отменяет контекст сессии.
func (s *Session) Close() {
	s.m.release(s)
	s.mu.Lock()
	cancel := s.cancel
	s.mu.Unlock()
	if cancel != nil {
		cancel(context.Canceled)
	}
}

func (s *Session) revoke(d *clientsdb.Denial) {
	s.mu.Lock()
	if s.denial == nil {
		s.denial = d
	}
	cancel := s.cancel
	s.mu.Unlock()
	if cancel != nil {
		cancel(d)
	}
}

func (s *Session) activeWithin(now time.Time, idle time.Duration) bool {
	return now.UnixNano()-s.lastActive.Load() < int64(idle)
}

// record учитывает n байт трафика и при исчерпании лимита отключает все сессии клиента.
func (s *Session) record(n int) {
	if n <= 0 {
		return
	}
	s.lastActive.Store(s.m.now().UnixNano())
	used := s.st.used.Add(uint64(n)) //nolint:gosec // n > 0 проверено выше
	if limit := s.st.limit.Load(); limit > 0 && used >= limit && s.st.exhausted.CompareAndSwap(false, true) {
		go s.m.revokeClient(s.st, clientsdb.ReasonTrafficExhausted)
	}
}

type meteredConn struct {
	net.Conn
	s *Session
}

func (c *meteredConn) Read(b []byte) (int, error) {
	n, err := c.Conn.Read(b)
	c.s.record(n)
	return n, err
}

func (c *meteredConn) Write(b []byte) (int, error) {
	n, err := c.Conn.Write(b)
	c.s.record(n)
	return n, err
}
