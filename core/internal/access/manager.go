// Package access применяет политику доступа клиентов: срок подписки, лимит трафика, лимит устройств.
// Менеджер ведёт учёт по Client ID, решает допуск при установке сессии и принудительно отключает
// клиентов, у которых политика перестала выполняться.
package access

import (
	"context"
	"sync"
	"sync/atomic"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
	"github.com/samosvalishe/free-turn-proxy/internal/logx"
)

const (
	// DefaultDeviceIdle - сколько устройство без трафика считается активным для лимита
	// одновременных устройств. WireGuard шлёт keepalive чаще, поэтому живое устройство не выпадает,
	// а брошенные сессии (смена телефона) не занимают слот до таймаута простоя релея.
	DefaultDeviceIdle = 3 * time.Minute

	// legacyDeviceKey - ключ устройства для клиентов без HWID: все они считаются одним устройством.
	legacyDeviceKey = "-"

	DefaultEnforceInterval = 5 * time.Second
	DefaultFlushInterval   = 30 * time.Second
)

// ClientSource - откуда менеджер берёт актуальную политику клиентов (*clientsdb.DB).
type ClientSource interface {
	Get(clientID string) (clientsdb.ClientInfo, bool)
}

// Options - необязательные параметры менеджера.
type Options struct {
	Now        func() time.Time
	Logger     logx.Logger
	DeviceIdle time.Duration
}

type clientState struct {
	id string

	// Горячий путь (каждый пакет): только атомики, без блокировок.
	used      atomic.Uint64
	limit     atomic.Uint64
	exhausted atomic.Bool

	// Остальное защищено Manager.mu.
	periodStart      time.Time
	createdAt        time.Time
	usageResetSeen   time.Time
	devicesResetSeen time.Time
	bound            map[string]struct{}
	lastSeen         time.Time
	sessions         map[*Session]struct{}
	dirty            bool
	savedUsed        uint64
}

// Manager - учёт и принудительное применение политик.
type Manager struct {
	src        ClientSource
	store      *UsageStore
	log        logx.Logger
	now        func() time.Time
	deviceIdle time.Duration

	mu      sync.Mutex
	clients map[string]*clientState
}

// NewManager создаёт менеджер и загружает сохранённый учёт.
func NewManager(src ClientSource, store *UsageStore, opts Options) (*Manager, error) {
	records, err := store.Load()
	if err != nil {
		return nil, err
	}
	m := &Manager{
		src:        src,
		store:      store,
		log:        opts.Logger,
		now:        opts.Now,
		deviceIdle: opts.DeviceIdle,
		clients:    make(map[string]*clientState, len(records)),
	}
	if m.now == nil {
		m.now = time.Now
	}
	if m.deviceIdle <= 0 {
		m.deviceIdle = DefaultDeviceIdle
	}
	for id, rec := range records {
		m.clients[id] = stateFromRecord(id, rec)
	}
	return m, nil
}

func stateFromRecord(id string, rec UsageRecord) *clientState {
	st := &clientState{
		id:               id,
		periodStart:      rec.PeriodStart,
		createdAt:        rec.CreatedAt,
		usageResetSeen:   rec.UsageResetSeen,
		devicesResetSeen: rec.DevicesResetSeen,
		lastSeen:         rec.LastSeen,
		sessions:         make(map[*Session]struct{}),
		bound:            make(map[string]struct{}, len(rec.BoundDevices)),
		savedUsed:        rec.Used,
	}
	st.used.Store(rec.Used)
	for _, key := range rec.BoundDevices {
		st.bound[key] = struct{}{}
	}
	return st
}

func (m *Manager) warnf(format string, args ...any) {
	if m.log != nil {
		m.log.Warnf(format, args...)
	}
}

func (m *Manager) infof(format string, args ...any) {
	if m.log != nil {
		m.log.Infof(format, args...)
	}
}

func (m *Manager) stateLocked(id string) *clientState {
	st, ok := m.clients[id]
	if !ok {
		st = &clientState{id: id, sessions: make(map[*Session]struct{}), bound: make(map[string]struct{}), dirty: true}
		m.clients[id] = st
	}
	return st
}

// syncLocked приводит учёт в соответствие с актуальной политикой: применяет команды сброса,
// переход в новое окно учёта и новый лимит.
func (m *Manager) syncLocked(st *clientState, info clientsdb.ClientInfo, now time.Time) {
	if !info.CreatedAt.Equal(st.createdAt) {
		// Запись клиента создана заново под тем же ID: прежний учёт и привязки к ней не относятся.
		st.createdAt = info.CreatedAt
		st.used.Store(0)
		st.bound = make(map[string]struct{})
		st.periodStart = time.Time{}
		st.dirty = true
	}
	if info.UsageResetAt.After(st.usageResetSeen) {
		st.usageResetSeen = info.UsageResetAt
		st.used.Store(0)
		st.dirty = true
	}
	if info.DevicesResetAt.After(st.devicesResetSeen) {
		st.devicesResetSeen = info.DevicesResetAt
		st.bound = make(map[string]struct{})
		st.dirty = true
	}
	window := info.ResetPeriod.WindowStart(now)
	if window.After(st.periodStart) {
		if !st.periodStart.IsZero() {
			st.used.Store(0)
		}
		st.periodStart = window
		st.dirty = true
	} else if info.ResetPeriod == clientsdb.ResetNever && !st.periodStart.IsZero() {
		st.periodStart = time.Time{}
		st.dirty = true
	}
	st.limit.Store(info.TrafficLimit)
	if info.TrafficLimit == 0 || st.used.Load() < info.TrafficLimit {
		st.exhausted.Store(false)
	}
}

// lifecycleReason проверяет условия, действующие и при допуске, и во время сессии.
func lifecycleReason(info clientsdb.ClientInfo, used uint64, now time.Time) clientsdb.Reason {
	switch {
	case info.Disabled:
		return clientsdb.ReasonDisabled
	case !info.ExpiresAt.IsZero() && !now.Before(info.ExpiresAt):
		return clientsdb.ReasonExpired
	case info.TrafficLimit > 0 && used >= info.TrafficLimit:
		return clientsdb.ReasonTrafficExhausted
	default:
		return 0
	}
}

func (m *Manager) activeDevicesLocked(st *clientState, now time.Time) map[string]struct{} {
	active := make(map[string]struct{}, len(st.sessions))
	for s := range st.sessions {
		if s.activeWithin(now, m.deviceIdle) {
			active[s.key] = struct{}{}
		}
	}
	return active
}

func deviceKey(hwid string) string {
	if hwid == "" {
		return legacyDeviceKey
	}
	return hwid
}

func (m *Manager) deviceReasonLocked(st *clientState, info clientsdb.ClientInfo, key string, now time.Time) clientsdb.Reason {
	if info.MaxDevices <= 0 {
		return 0
	}
	if info.BindDevices {
		if key == legacyDeviceKey {
			return clientsdb.ReasonHWIDRequired
		}
		if _, ok := st.bound[key]; !ok && len(st.bound) >= info.MaxDevices {
			return clientsdb.ReasonDeviceLimit
		}
		return 0
	}
	active := m.activeDevicesLocked(st, now)
	if _, ok := active[key]; !ok && len(active) >= info.MaxDevices {
		return clientsdb.ReasonDeviceLimit
	}
	return 0
}

func (m *Manager) profileLocked(st *clientState, info clientsdb.ClientInfo, now time.Time) *clientsdb.Profile {
	p := &clientsdb.Profile{
		Name:         info.Name,
		TrafficLimit: info.TrafficLimit,
		TrafficUsed:  st.used.Load(),
		MaxDevices:   info.MaxDevices,
		ServerTime:   now.Unix(),
	}
	if !info.ExpiresAt.IsZero() {
		p.ExpiresAt = info.ExpiresAt.Unix()
	}
	if info.TrafficLimit > 0 {
		if next := info.ResetPeriod.NextReset(now); !next.IsZero() {
			p.ResetAt = next.Unix()
		}
	}
	if info.BindDevices {
		p.ActiveDevices = len(st.bound)
	} else {
		p.ActiveDevices = len(m.activeDevicesLocked(st, now))
	}
	return p
}

// Admit решает, пускать ли клиента. Успех - зарегистрированная сессия, которую вызывающий обязан
// закрыть (Session.Close). Отказ - *clientsdb.Denial с причиной и профилем подписки.
func (m *Manager) Admit(h clientsdb.Hello) (*Session, error) {
	info, ok := m.src.Get(h.ID)
	if !ok {
		return nil, &clientsdb.Denial{Reason: clientsdb.ReasonUnauthorized}
	}
	now := m.now()

	m.mu.Lock()
	defer m.mu.Unlock()
	st := m.stateLocked(h.ID)
	m.syncLocked(st, info, now)

	key := deviceKey(h.HWID)
	reason := lifecycleReason(info, st.used.Load(), now)
	if reason == 0 {
		reason = m.deviceReasonLocked(st, info, key, now)
	}
	if reason != 0 {
		return nil, &clientsdb.Denial{Reason: reason, Profile: m.profileLocked(st, info, now)}
	}

	if info.MaxDevices > 0 && info.BindDevices {
		if _, bound := st.bound[key]; !bound {
			st.bound[key] = struct{}{}
			st.dirty = true
		}
	}
	s := newSession(m, st, key, now)
	st.sessions[s] = struct{}{}
	st.lastSeen = now
	return s, nil
}

// Query отвечает на запрос профиля без открытия сессии: ничего не привязывает и не занимает слот
// устройства. Отказ приходит как *clientsdb.Denial с профилем, как и при Admit.
func (m *Manager) Query(h clientsdb.Hello) (*clientsdb.Profile, error) {
	info, ok := m.src.Get(h.ID)
	if !ok {
		return nil, &clientsdb.Denial{Reason: clientsdb.ReasonUnauthorized}
	}
	now := m.now()

	m.mu.Lock()
	defer m.mu.Unlock()
	st := m.stateLocked(h.ID)
	m.syncLocked(st, info, now)

	reason := lifecycleReason(info, st.used.Load(), now)
	if reason == 0 {
		reason = m.deviceReasonLocked(st, info, deviceKey(h.HWID), now)
	}
	profile := m.profileLocked(st, info, now)
	if reason != 0 {
		return nil, &clientsdb.Denial{Reason: reason, Profile: profile}
	}
	return profile, nil
}

// Profile возвращает текущий профиль подписки клиента для ответа в сессии.
func (m *Manager) Profile(clientID string) (*clientsdb.Profile, bool) {
	info, ok := m.src.Get(clientID)
	if !ok {
		return nil, false
	}
	now := m.now()
	m.mu.Lock()
	defer m.mu.Unlock()
	st := m.stateLocked(clientID)
	m.syncLocked(st, info, now)
	return m.profileLocked(st, info, now), true
}

func (m *Manager) release(s *Session) {
	m.mu.Lock()
	defer m.mu.Unlock()
	delete(s.st.sessions, s)
	s.st.lastSeen = m.now()
}

// revokeClient отключает все сессии клиента.
func (m *Manager) revokeClient(st *clientState, reason clientsdb.Reason) {
	m.mu.Lock()
	sessions := make([]*Session, 0, len(st.sessions))
	for s := range st.sessions {
		sessions = append(sessions, s)
	}
	m.mu.Unlock()
	for _, s := range sessions {
		s.revoke(&clientsdb.Denial{Reason: reason})
	}
	if len(sessions) > 0 {
		m.infof("access: client=%s disconnected (%s), sessions=%d", st.id, reason, len(sessions))
	}
}

// Enforce сверяет активные сессии с актуальной политикой и отключает нарушающие её.
func (m *Manager) Enforce() {
	now := m.now()
	type victim struct {
		st     *clientState
		reason clientsdb.Reason
	}
	var victims []victim

	m.mu.Lock()
	for id, st := range m.clients {
		if len(st.sessions) == 0 {
			continue
		}
		info, ok := m.src.Get(id)
		if !ok {
			victims = append(victims, victim{st, clientsdb.ReasonUnauthorized})
			continue
		}
		m.syncLocked(st, info, now)
		if reason := lifecycleReason(info, st.used.Load(), now); reason != 0 {
			victims = append(victims, victim{st, reason})
		}
	}
	m.mu.Unlock()

	for _, v := range victims {
		m.revokeClient(v.st, v.reason)
	}
}

// Flush сохраняет учёт на диск, если он изменился, и забывает клиентов, удалённых из базы.
func (m *Manager) Flush() error {
	m.mu.Lock()
	defer m.mu.Unlock()

	changed := false
	records := make(map[string]UsageRecord, len(m.clients))
	for id, st := range m.clients {
		if _, exists := m.src.Get(id); !exists && len(st.sessions) == 0 {
			delete(m.clients, id)
			changed = true
			continue
		}
		used := st.used.Load()
		if st.dirty || used != st.savedUsed {
			changed = true
		}
		rec := UsageRecord{
			Used:             used,
			PeriodStart:      st.periodStart,
			CreatedAt:        st.createdAt,
			UsageResetSeen:   st.usageResetSeen,
			DevicesResetSeen: st.devicesResetSeen,
			LastSeen:         st.lastSeen,
		}
		for key := range st.bound {
			rec.BoundDevices = append(rec.BoundDevices, key)
		}
		records[id] = rec
	}
	if !changed {
		return nil
	}
	if err := m.store.Save(records); err != nil {
		return err
	}
	for _, st := range m.clients {
		st.dirty = false
		st.savedUsed = st.used.Load()
	}
	return nil
}

// Run принудительно применяет политику и периодически сохраняет учёт до отмены ctx;
// при остановке выполняет финальное сохранение.
func (m *Manager) Run(ctx context.Context, enforceEvery, flushEvery time.Duration) {
	if enforceEvery <= 0 {
		enforceEvery = DefaultEnforceInterval
	}
	if flushEvery <= 0 {
		flushEvery = DefaultFlushInterval
	}
	enforce := time.NewTicker(enforceEvery)
	defer enforce.Stop()
	flush := time.NewTicker(flushEvery)
	defer flush.Stop()
	for {
		select {
		case <-ctx.Done():
			if err := m.Flush(); err != nil {
				m.warnf("access: final usage flush: %v", err)
			}
			return
		case <-enforce.C:
			m.Enforce()
		case <-flush.C:
			if err := m.Flush(); err != nil {
				m.warnf("access: usage flush: %v", err)
			}
		}
	}
}
