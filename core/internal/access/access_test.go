package access

import (
	"context"
	"errors"
	"net"
	"path/filepath"
	"sync"
	"testing"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
)

const (
	gib   = uint64(1) << 30
	devA  = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
	devB  = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
	devC  = "cccccccccccccccccccccccccccccccc"
	cid   = "e8030ba252344e536664d96f4544d64d"
	noHWD = ""
)

type fakeClock struct {
	mu sync.Mutex
	t  time.Time
}

func newClock() *fakeClock {
	return &fakeClock{t: time.Date(2026, time.December, 17, 12, 0, 0, 0, time.UTC)}
}

func (c *fakeClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.t
}

func (c *fakeClock) Advance(d time.Duration) {
	c.mu.Lock()
	c.t = c.t.Add(d)
	c.mu.Unlock()
}

type env struct {
	t     *testing.T
	clock *fakeClock
	db    *clientsdb.DB
	mgr   *Manager
	admin *Admin
	dir   string
}

func newEnv(t *testing.T) *env {
	t.Helper()
	dir := t.TempDir()
	db, err := clientsdb.New(filepath.Join(dir, "clients.json"))
	if err != nil {
		t.Fatal(err)
	}
	e := &env{t: t, clock: newClock(), db: db, dir: dir}
	e.mgr = e.newManager()
	e.admin = NewAdmin(db, e.mgr)
	return e
}

func (e *env) newManager() *Manager {
	e.t.Helper()
	m, err := NewManager(e.db, NewUsageStore(filepath.Join(e.dir, "usage.json")), Options{Now: e.clock.Now})
	if err != nil {
		e.t.Fatal(err)
	}
	return m
}

func (e *env) put(info clientsdb.ClientInfo) {
	e.t.Helper()
	if err := e.db.Put(cid, info); err != nil {
		e.t.Fatal(err)
	}
}

func (e *env) admit(hwid string) (*Session, error) {
	return e.mgr.Admit(clientsdb.Hello{ID: cid, Mode: clientsdb.ModeUDP, HWID: hwid})
}

func reasonOf(t *testing.T, err error) clientsdb.Reason {
	t.Helper()
	var d *clientsdb.Denial
	if !errors.As(err, &d) {
		t.Fatalf("err = %v, want *Denial", err)
	}
	return d.Reason
}

type sinkConn struct{ net.Conn }

func (sinkConn) Read(b []byte) (int, error)  { return len(b), nil }
func (sinkConn) Write(b []byte) (int, error) { return len(b), nil }

func waitDone(t *testing.T, ctx context.Context) {
	t.Helper()
	select {
	case <-ctx.Done():
	case <-time.After(2 * time.Second):
		t.Fatal("context was not cancelled")
	}
}

func TestUnknownClientIsUnauthorized(t *testing.T) {
	e := newEnv(t)
	_, err := e.admit(devA)
	if reasonOf(t, err) != clientsdb.ReasonUnauthorized {
		t.Fatalf("err = %v", err)
	}
}

func TestLifecycleDenials(t *testing.T) {
	for name, tc := range map[string]struct {
		info   clientsdb.ClientInfo
		reason clientsdb.Reason
	}{
		"disabled": {clientsdb.ClientInfo{Disabled: true}, clientsdb.ReasonDisabled},
		"expired":  {clientsdb.ClientInfo{ExpiresAt: newClock().Now().Add(-time.Hour)}, clientsdb.ReasonExpired},
	} {
		t.Run(name, func(t *testing.T) {
			e := newEnv(t)
			e.put(tc.info)
			_, err := e.admit(devA)
			if reasonOf(t, err) != tc.reason {
				t.Fatalf("err = %v, want %v", err, tc.reason)
			}
		})
	}
}

func TestDenialCarriesProfile(t *testing.T) {
	e := newEnv(t)
	exp := e.clock.Now().Add(-time.Minute)
	e.put(clientsdb.ClientInfo{Name: "alice", ExpiresAt: exp, TrafficLimit: 5 * gib, MaxDevices: 2})
	_, err := e.admit(devA)
	var d *clientsdb.Denial
	if !errors.As(err, &d) || d.Profile == nil {
		t.Fatalf("err = %v, want denial with profile", err)
	}
	if d.Profile.Name != "alice" || d.Profile.ExpiresAt != exp.Unix() || d.Profile.TrafficLimit != 5*gib || d.Profile.ServerTime != e.clock.Now().Unix() {
		t.Fatalf("profile = %+v", d.Profile)
	}
}

func TestTrafficLimitDisconnectsAllSessionsAndBlocksReconnect(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{TrafficLimit: 1000})
	s1, err := e.admit(devA)
	if err != nil {
		t.Fatal(err)
	}
	s2, err := e.admit(devA)
	if err != nil {
		t.Fatal(err)
	}
	ctx1, ctx2 := s1.Context(t.Context()), s2.Context(t.Context())
	conn := s1.Conn(sinkConn{})

	if _, err = conn.Write(make([]byte, 600)); err != nil {
		t.Fatal(err)
	}
	select {
	case <-ctx1.Done():
		t.Fatal("revoked below the limit")
	case <-time.After(50 * time.Millisecond):
	}
	if _, err = conn.Read(make([]byte, 500)); err != nil { // чтение тоже считается
		t.Fatal(err)
	}
	waitDone(t, ctx1)
	waitDone(t, ctx2)
	var d *clientsdb.Denial
	if !errors.As(context.Cause(ctx2), &d) || d.Reason != clientsdb.ReasonTrafficExhausted {
		t.Fatalf("cause = %v", context.Cause(ctx2))
	}
	s1.Close()
	s2.Close()

	_, err = e.admit(devA)
	if reasonOf(t, err) != clientsdb.ReasonTrafficExhausted {
		t.Fatalf("reconnect err = %v", err)
	}
	view, _ := e.admin.Get(cid)
	if view.Status != StatusExhausted || view.TrafficUsed != 1100 {
		t.Fatalf("view = %+v", view)
	}
}

func TestRevokeBeforeContextIsStillApplied(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{})
	s, err := e.admit(devA)
	if err != nil {
		t.Fatal(err)
	}
	s.revoke(&clientsdb.Denial{Reason: clientsdb.ReasonDisabled})
	waitDone(t, s.Context(t.Context()))
}

func TestUsageResetByAdminRestoresAccess(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{TrafficLimit: 100})
	s, _ := e.admit(devA)
	_, _ = s.Conn(sinkConn{}).Write(make([]byte, 150))
	s.Close()
	if _, err := e.admit(devA); err == nil {
		t.Fatal("must be exhausted")
	}
	e.clock.Advance(time.Second)
	if _, err := e.admin.ResetUsage(cid); err != nil {
		t.Fatal(err)
	}
	s, err := e.admit(devA)
	if err != nil {
		t.Fatalf("after reset: %v", err)
	}
	// Лимит снова срабатывает: флаг исчерпания сброшен вместе со счётчиком.
	ctx := s.Context(t.Context())
	_, _ = s.Conn(sinkConn{}).Write(make([]byte, 150))
	waitDone(t, ctx)
}

func TestRaisingLimitUnblocksClient(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{TrafficLimit: 100})
	s, _ := e.admit(devA)
	_, _ = s.Conn(sinkConn{}).Write(make([]byte, 150))
	s.Close()
	limit := uint64(1000)
	if _, err := e.admin.Update(cid, Patch{TrafficLimit: &limit}); err != nil {
		t.Fatal(err)
	}
	if _, err := e.admit(devA); err != nil {
		t.Fatalf("after raising limit: %v", err)
	}
}

func TestPeriodicResetStartsNewWindow(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{TrafficLimit: 100, ResetPeriod: clientsdb.ResetMonthly})
	s, _ := e.admit(devA)
	_, _ = s.Conn(sinkConn{}).Write(make([]byte, 150))
	s.Close()
	if _, err := e.admit(devA); reasonOf(t, err) != clientsdb.ReasonTrafficExhausted {
		t.Fatalf("err = %v", err)
	}
	e.clock.Advance(20 * 24 * time.Hour) // 6 января
	s, err := e.admit(devA)
	if err != nil {
		t.Fatalf("new window: %v", err)
	}
	s.Close()
	p, _ := e.mgr.Profile(cid)
	if p.TrafficUsed != 0 || p.ResetAt != time.Date(2027, 2, 1, 0, 0, 0, 0, time.UTC).Unix() {
		t.Fatalf("profile = %+v", p)
	}
}

func TestConcurrentDeviceLimit(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{MaxDevices: 1})
	a1, err := e.admit(devA)
	if err != nil {
		t.Fatal(err)
	}
	// Тот же HWID с другой сессией - то же устройство (клиент открывает много соединений).
	a2, err := e.admit(devA)
	if err != nil {
		t.Fatalf("second connection of the same device: %v", err)
	}
	if _, err = e.admit(devB); reasonOf(t, err) != clientsdb.ReasonDeviceLimit {
		t.Fatalf("second device err = %v", err)
	}
	// Брошенные сессии освобождают слот после простоя, не дожидаясь таймаута релея.
	e.clock.Advance(DefaultDeviceIdle + time.Second)
	b, err := e.admit(devB)
	if err != nil {
		t.Fatalf("after idle grace: %v", err)
	}
	b.Close()
	a1.Close()
	a2.Close()
}

func TestActiveTrafficKeepsDeviceSlot(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{MaxDevices: 1})
	a, _ := e.admit(devA)
	conn := a.Conn(sinkConn{})
	e.clock.Advance(DefaultDeviceIdle - time.Second)
	_, _ = conn.Write([]byte("keepalive"))
	e.clock.Advance(2 * time.Second)
	if _, err := e.admit(devB); reasonOf(t, err) != clientsdb.ReasonDeviceLimit {
		t.Fatalf("err = %v", err)
	}
}

func TestLegacyClientsShareOneDevice(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{MaxDevices: 1})
	if _, err := e.admit(noHWD); err != nil {
		t.Fatal(err)
	}
	if _, err := e.admit(noHWD); err != nil {
		t.Fatalf("legacy connection: %v", err)
	}
	if _, err := e.admit(devA); reasonOf(t, err) != clientsdb.ReasonDeviceLimit {
		t.Fatalf("err = %v", err)
	}
}

func TestBoundDevices(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{MaxDevices: 2, BindDevices: true})
	for _, hwid := range []string{devA, devB} {
		s, err := e.admit(hwid)
		if err != nil {
			t.Fatal(err)
		}
		s.Close()
	}
	// Привязка переживает простой: третье устройство отклонено, привязанные пускаются всегда.
	e.clock.Advance(24 * time.Hour)
	if _, err := e.admit(devC); reasonOf(t, err) != clientsdb.ReasonDeviceLimit {
		t.Fatalf("err = %v", err)
	}
	if _, err := e.admit(noHWD); reasonOf(t, err) != clientsdb.ReasonHWIDRequired {
		t.Fatalf("err = %v", err)
	}
	if _, err := e.admit(devA); err != nil {
		t.Fatalf("bound device: %v", err)
	}
	e.clock.Advance(time.Second)
	if _, err := e.admin.ResetDevices(cid); err != nil {
		t.Fatal(err)
	}
	if _, err := e.admit(devC); err != nil {
		t.Fatalf("after unbind: %v", err)
	}
	view, _ := e.admin.Get(cid)
	if view.ActiveDevices != 1 || len(view.BoundDevices) != 1 || view.BoundDevices[0] != devC {
		t.Fatalf("view = %+v", view)
	}
}

func TestEnforceRevokesExpiredDisabledAndRemoved(t *testing.T) {
	for name, trigger := range map[string]func(e *env){
		"expired": func(e *env) { e.clock.Advance(2 * time.Hour); e.mgr.Enforce() },
		"disabled": func(e *env) {
			_, _ = e.db.Update(cid, func(c *clientsdb.ClientInfo) error { c.Disabled = true; return nil })
			e.mgr.Enforce()
		},
		"removed": func(e *env) { _ = e.db.Remove(cid); e.mgr.Enforce() },
	} {
		t.Run(name, func(t *testing.T) {
			e := newEnv(t)
			e.put(clientsdb.ClientInfo{ExpiresAt: e.clock.Now().Add(time.Hour)})
			s, err := e.admit(devA)
			if err != nil {
				t.Fatal(err)
			}
			ctx := s.Context(t.Context())
			trigger(e)
			waitDone(t, ctx)
		})
	}
}

func TestUsageSurvivesRestart(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{TrafficLimit: 10 * gib, MaxDevices: 2, BindDevices: true})
	s, _ := e.admit(devA)
	_, _ = s.Conn(sinkConn{}).Write(make([]byte, 4096))
	s.Close()
	if err := e.mgr.Flush(); err != nil {
		t.Fatal(err)
	}

	restarted := e.newManager()
	p, ok := restarted.Profile(cid)
	if !ok || p.TrafficUsed != 4096 || p.ActiveDevices != 1 {
		t.Fatalf("profile after restart = %+v/%v", p, ok)
	}
}

func TestRecreatedClientStartsFresh(t *testing.T) {
	e := newEnv(t)
	if _, err := e.admin.Create(cid, Patch{TrafficLimit: ptr(gib)}); err != nil {
		t.Fatal(err)
	}
	s, _ := e.admit(devA)
	_, _ = s.Conn(sinkConn{}).Write(make([]byte, 4096))
	s.Close()
	e.clock.Advance(time.Minute)
	if err := e.admin.Delete(cid); err != nil {
		t.Fatal(err)
	}
	if _, err := e.admin.Create(cid, Patch{TrafficLimit: ptr(gib)}); err != nil {
		t.Fatal(err)
	}
	v, _ := e.admin.Get(cid)
	if v.TrafficUsed != 0 {
		t.Fatalf("recreated client inherited usage: %d", v.TrafficUsed)
	}
}

func TestFlushForgetsRemovedClients(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{})
	s, _ := e.admit(devA)
	s.Close()
	if err := e.mgr.Flush(); err != nil {
		t.Fatal(err)
	}
	_ = e.db.Remove(cid)
	if err := e.mgr.Flush(); err != nil {
		t.Fatal(err)
	}
	records, err := NewUsageStore(filepath.Join(e.dir, "usage.json")).Load()
	if err != nil || len(records) != 0 {
		t.Fatalf("records = %v/%v", records, err)
	}
}

func ptr[T any](v T) *T { return &v }

func TestAdminCreateUpdateAndValidation(t *testing.T) {
	e := newEnv(t)
	exp := e.clock.Now().Add(10 * 24 * time.Hour).Format(time.RFC3339)
	v, err := e.admin.Create("", Patch{Name: ptr("Alice"), ExpiresAt: &exp, TrafficLimit: ptr(50 * gib), ResetPeriod: ptr(clientsdb.ResetMonthly), MaxDevices: ptr(3)})
	if err != nil {
		t.Fatal(err)
	}
	if len(v.ID) != 32 || v.Name != "Alice" || v.DaysLeft == nil || *v.DaysLeft != 10 || v.Status != StatusActive || v.CreatedAt == nil {
		t.Fatalf("created = %+v", v)
	}

	v, err = e.admin.Update(v.ID, Patch{ExtendDays: ptr(30)})
	if err != nil || *v.DaysLeft != 40 {
		t.Fatalf("extend = %+v/%v", v, err)
	}
	v, err = e.admin.Update(v.ID, Patch{TrafficLimit: ptr(uint64(0))})
	if err != nil || v.ResetPeriod != clientsdb.ResetNever || v.TrafficLimit != 0 {
		t.Fatalf("dropping the limit must drop the reset period: %+v/%v", v, err)
	}
	v, err = e.admin.Update(v.ID, Patch{ExpiresAt: ptr("")})
	if err != nil || v.ExpiresAt != nil || v.DaysLeft != nil {
		t.Fatalf("clear expiry = %+v/%v", v, err)
	}

	for name, p := range map[string]Patch{
		"extend unlimited":  {ExtendDays: ptr(5)},
		"bad date":          {ExpiresAt: ptr("tomorrow")},
		"negative extend":   {ExtendDays: ptr(-1)},
		"bind without devs": {MaxDevices: ptr(0), BindDevices: ptr(true)},
		"reset without cap": {ResetPeriod: ptr(clientsdb.ResetDaily)},
	} {
		if _, err = e.admin.Update(v.ID, p); !errors.Is(err, ErrInvalid) {
			t.Errorf("%s: err = %v, want ErrInvalid", name, err)
		}
	}
	if _, err = e.admin.Create("bad id!", Patch{}); !errors.Is(err, ErrInvalid) {
		t.Errorf("bad id err = %v", err)
	}
	if _, err = e.admin.Create(v.ID, Patch{}); !errors.Is(err, clientsdb.ErrExists) {
		t.Errorf("duplicate err = %v", err)
	}
	if _, err = e.admin.Update("missing", Patch{}); !errors.Is(err, clientsdb.ErrNotFound) {
		t.Errorf("missing err = %v", err)
	}
}

func TestExtendFromNowWhenAlreadyExpired(t *testing.T) {
	e := newEnv(t)
	past := e.clock.Now().Add(-48 * time.Hour).Format(time.RFC3339)
	v, err := e.admin.Create(cid, Patch{ExpiresAt: &past})
	if err != nil || v.Status != StatusExpired {
		t.Fatalf("created = %+v/%v", v, err)
	}
	v, err = e.admin.Update(cid, Patch{ExtendDays: ptr(30)})
	if err != nil || v.Status != StatusActive || *v.DaysLeft != 30 {
		t.Fatalf("extend expired = %+v/%v", v, err)
	}
}

func TestAdminDeleteDisconnectsClient(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{})
	s, _ := e.admit(devA)
	ctx := s.Context(t.Context())
	if err := e.admin.Delete(cid); err != nil {
		t.Fatal(err)
	}
	waitDone(t, ctx)
	if err := e.admin.Delete(cid); !errors.Is(err, clientsdb.ErrNotFound) {
		t.Fatalf("second delete err = %v", err)
	}
}

func TestStatsAndViewsOrdering(t *testing.T) {
	e := newEnv(t)
	for id, name := range map[string]string{"b": "bob", "a": "Alice", "c": "alice"} {
		if err := e.db.Put(id, clientsdb.ClientInfo{Name: name}); err != nil {
			t.Fatal(err)
		}
	}
	s, err := e.mgr.Admit(clientsdb.Hello{ID: "a", HWID: devA})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = s.Conn(sinkConn{}).Write(make([]byte, 10))
	views := e.admin.List()
	if len(views) != 3 || views[0].ID != "a" || views[1].ID != "c" || views[2].ID != "b" {
		t.Fatalf("order = %+v", views)
	}
	st := e.admin.Stats()
	if st.Clients != 3 || st.ActiveClients != 1 || st.ActiveSessions != 1 || st.TrafficUsed != 10 {
		t.Fatalf("stats = %+v", st)
	}
}

func TestRunFlushesOnShutdown(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{})
	s, _ := e.admit(devA)
	_, _ = s.Conn(sinkConn{}).Write(make([]byte, 77))
	s.Close()

	ctx, cancel := context.WithCancel(t.Context())
	done := make(chan struct{})
	go func() { e.mgr.Run(ctx, time.Hour, time.Hour); close(done) }()
	cancel()
	<-done
	records, err := NewUsageStore(filepath.Join(e.dir, "usage.json")).Load()
	if err != nil || records[cid].Used != 77 {
		t.Fatalf("records = %+v/%v", records, err)
	}
}

func TestQueryReportsProfileWithoutOccupyingDevice(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{Name: "alice", MaxDevices: 1})
	for i := 0; i < 3; i++ {
		p, err := e.mgr.Query(clientsdb.Hello{ID: cid, Mode: clientsdb.ModeQuery, HWID: devA})
		if err != nil || p == nil || p.Name != "alice" {
			t.Fatalf("query %d: profile=%+v err=%v", i, p, err)
		}
	}
	// Запросы не заняли единственный слот: другое устройство по-прежнему допускается.
	s, err := e.admit(devB)
	if err != nil {
		t.Fatalf("admit after queries: %v", err)
	}
	s.Close()
}

func TestQueryReportsDenialWithProfile(t *testing.T) {
	e := newEnv(t)
	e.put(clientsdb.ClientInfo{Name: "bob", ExpiresAt: e.clock.Now().Add(-time.Minute)})
	_, err := e.mgr.Query(clientsdb.Hello{ID: cid, Mode: clientsdb.ModeQuery, HWID: devA})
	var d *clientsdb.Denial
	if !errors.As(err, &d) || d.Reason != clientsdb.ReasonExpired || d.Profile == nil || d.Profile.Name != "bob" {
		t.Fatalf("err = %v, want expired denial with profile", err)
	}
}

func TestQueryUnknownClientIsUnauthorized(t *testing.T) {
	e := newEnv(t)
	_, err := e.mgr.Query(clientsdb.Hello{ID: cid, Mode: clientsdb.ModeQuery})
	if reasonOf(t, err) != clientsdb.ReasonUnauthorized {
		t.Fatalf("err = %v", err)
	}
}
