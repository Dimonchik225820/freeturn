package access

import (
	"sort"
	"strings"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
)

// Status - сводное состояние клиента для администратора.
type Status string

const (
	StatusActive    Status = "active"
	StatusDisabled  Status = "disabled"
	StatusExpired   Status = "expired"
	StatusExhausted Status = "exhausted"
)

// ClientView - представление клиента для API и CLI: политика плюс текущий учёт.
type ClientView struct {
	ID       string `json:"id"`
	Name     string `json:"name,omitempty"`
	Comment  string `json:"comment,omitempty"`
	Disabled bool   `json:"disabled"`
	Status   Status `json:"status"`

	CreatedAt *time.Time `json:"created_at,omitempty"`
	ExpiresAt *time.Time `json:"expires_at,omitempty"`
	// DaysLeft - полных суток до окончания подписки (0 - меньше суток); отсутствует у бессрочных.
	DaysLeft *int `json:"days_left,omitempty"`

	TrafficLimit uint64                `json:"traffic_limit"`
	TrafficUsed  uint64                `json:"traffic_used"`
	ResetPeriod  clientsdb.ResetPeriod `json:"reset_period,omitempty"`
	NextReset    *time.Time            `json:"next_reset,omitempty"`

	MaxDevices     int      `json:"max_devices"`
	BindDevices    bool     `json:"bind_devices"`
	ActiveDevices  int      `json:"active_devices"`
	BoundDevices   []string `json:"bound_devices,omitempty"`
	ActiveSessions int      `json:"active_sessions"`

	LastSeen *time.Time `json:"last_seen,omitempty"`
}

func timePtr(t time.Time) *time.Time {
	if t.IsZero() {
		return nil
	}
	t = t.UTC()
	return &t
}

func statusOf(info clientsdb.ClientInfo, used uint64, now time.Time) Status {
	switch lifecycleReason(info, used, now) {
	case clientsdb.ReasonDisabled:
		return StatusDisabled
	case clientsdb.ReasonExpired:
		return StatusExpired
	case clientsdb.ReasonTrafficExhausted:
		return StatusExhausted
	default:
		return StatusActive
	}
}

// View строит представление клиента. Для неизвестного ID возвращает false.
func (m *Manager) View(clientID string) (ClientView, bool) {
	info, ok := m.src.Get(clientID)
	if !ok {
		return ClientView{}, false
	}
	now := m.now()
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.viewLocked(clientID, info, now), true
}

// Views возвращает представления всех клиентов, отсортированные по имени и ID.
func (m *Manager) Views(infos map[string]clientsdb.ClientInfo) []ClientView {
	now := m.now()
	m.mu.Lock()
	defer m.mu.Unlock()
	views := make([]ClientView, 0, len(infos))
	for id, info := range infos {
		views = append(views, m.viewLocked(id, info, now))
	}
	sort.Slice(views, func(i, j int) bool {
		a, b := strings.ToLower(views[i].Name), strings.ToLower(views[j].Name)
		if a != b {
			return a < b
		}
		return views[i].ID < views[j].ID
	})
	return views
}

func (m *Manager) viewLocked(id string, info clientsdb.ClientInfo, now time.Time) ClientView {
	st := m.stateLocked(id)
	m.syncLocked(st, info, now)
	used := st.used.Load()
	v := ClientView{
		ID:             id,
		Name:           info.Name,
		Comment:        info.Comment,
		Disabled:       info.Disabled,
		Status:         statusOf(info, used, now),
		CreatedAt:      timePtr(info.CreatedAt),
		ExpiresAt:      timePtr(info.ExpiresAt),
		TrafficLimit:   info.TrafficLimit,
		TrafficUsed:    used,
		ResetPeriod:    info.ResetPeriod,
		MaxDevices:     info.MaxDevices,
		BindDevices:    info.BindDevices,
		ActiveSessions: len(st.sessions),
		LastSeen:       timePtr(st.lastSeen),
	}
	if !info.ExpiresAt.IsZero() {
		days := int(info.ExpiresAt.Sub(now) / (24 * time.Hour))
		if days < 0 {
			days = 0
		}
		v.DaysLeft = &days
	}
	if info.TrafficLimit > 0 {
		v.NextReset = timePtr(info.ResetPeriod.NextReset(now))
	}
	if info.BindDevices {
		v.ActiveDevices = len(st.bound)
		for key := range st.bound {
			v.BoundDevices = append(v.BoundDevices, key)
		}
		sort.Strings(v.BoundDevices)
	} else {
		v.ActiveDevices = len(m.activeDevicesLocked(st, now))
	}
	return v
}

// Stats - сводка по серверу.
type Stats struct {
	Clients        int    `json:"clients"`
	ActiveClients  int    `json:"active_clients"`
	ActiveSessions int    `json:"active_sessions"`
	TrafficUsed    uint64 `json:"traffic_used"`
}

// Stats возвращает сводку по всем клиентам из infos.
func (m *Manager) Stats(infos map[string]clientsdb.ClientInfo) Stats {
	m.mu.Lock()
	defer m.mu.Unlock()
	s := Stats{Clients: len(infos)}
	for id := range infos {
		st, ok := m.clients[id]
		if !ok {
			continue
		}
		s.TrafficUsed += st.used.Load()
		if n := len(st.sessions); n > 0 {
			s.ActiveClients++
			s.ActiveSessions += n
		}
	}
	return s
}
