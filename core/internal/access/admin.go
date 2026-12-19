package access

import (
	"crypto/rand"
	"encoding/hex"
	"fmt"
	"regexp"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
)

// ErrInvalid - ошибка в данных запроса администратора (в API - 400); совпадает с clientsdb.ErrInvalid.
var ErrInvalid = clientsdb.ErrInvalid

var adminIDPattern = regexp.MustCompile(`^[A-Za-z0-9._-]{1,128}$`)

// Patch - изменение клиента: заданные поля применяются, остальные не трогаются.
// Теги JSON - тело REST API.
type Patch struct {
	Name     *string `json:"name"`
	Comment  *string `json:"comment"`
	Disabled *bool   `json:"disabled"`
	// ExpiresAt - окончание подписки в RFC 3339; пустая строка делает подписку бессрочной.
	ExpiresAt *string `json:"expires_at"`
	// ExtendDays продлевает подписку на N суток от большего из «сейчас» и текущего окончания.
	ExtendDays *int `json:"extend_days"`
	// TrafficLimit - лимит за окно учёта в байтах, 0 - без лимита.
	TrafficLimit *uint64                `json:"traffic_limit"`
	ResetPeriod  *clientsdb.ResetPeriod `json:"reset_period"`
	// MaxDevices - лимит устройств, 0 - без лимита.
	MaxDevices  *int  `json:"max_devices"`
	BindDevices *bool `json:"bind_devices"`
}

func (p Patch) apply(info *clientsdb.ClientInfo, now time.Time) error {
	if p.Name != nil {
		info.Name = *p.Name
	}
	if p.Comment != nil {
		info.Comment = *p.Comment
	}
	if p.Disabled != nil {
		info.Disabled = *p.Disabled
	}
	if p.ExpiresAt != nil {
		if *p.ExpiresAt == "" {
			info.ExpiresAt = time.Time{}
		} else {
			t, err := time.Parse(time.RFC3339, *p.ExpiresAt)
			if err != nil {
				return fmt.Errorf("%w: expires_at must be RFC 3339: %v", ErrInvalid, err)
			}
			info.ExpiresAt = t.UTC()
		}
	}
	if p.ExtendDays != nil {
		if *p.ExtendDays <= 0 || *p.ExtendDays > 3650 {
			return fmt.Errorf("%w: extend_days must be in 1..3650", ErrInvalid)
		}
		if info.ExpiresAt.IsZero() {
			return fmt.Errorf("%w: client has no expiry to extend; set expires_at", ErrInvalid)
		}
		base := info.ExpiresAt
		if base.Before(now) {
			base = now
		}
		info.ExpiresAt = base.AddDate(0, 0, *p.ExtendDays)
	}
	if p.TrafficLimit != nil {
		info.TrafficLimit = *p.TrafficLimit
		if info.TrafficLimit == 0 {
			info.ResetPeriod = clientsdb.ResetNever
		}
	}
	if p.ResetPeriod != nil {
		info.ResetPeriod = *p.ResetPeriod
	}
	if p.MaxDevices != nil {
		info.MaxDevices = *p.MaxDevices
		if info.MaxDevices == 0 {
			info.BindDevices = false
		}
	}
	if p.BindDevices != nil {
		info.BindDevices = *p.BindDevices
	}
	if err := info.Validate(); err != nil {
		return fmt.Errorf("%w: %v", ErrInvalid, err)
	}
	return nil
}

// Admin - операции администратора над клиентами. Используется и REST API, и CLI: все изменения
// идут через clients.json, а сбросы - через метки времени, поэтому работают и при запущенном сервере.
type Admin struct {
	db  *clientsdb.DB
	mgr *Manager
	now func() time.Time
}

func NewAdmin(db *clientsdb.DB, mgr *Manager) *Admin {
	return &Admin{db: db, mgr: mgr, now: mgr.now}
}

// NewClientID генерирует случайный Client ID (32 hex-символа, как у приложения).
func NewClientID() (string, error) {
	var b [16]byte
	if _, err := rand.Read(b[:]); err != nil {
		return "", fmt.Errorf("generate client id: %w", err)
	}
	return hex.EncodeToString(b[:]), nil
}

func (a *Admin) List() []ClientView {
	return a.mgr.Views(a.db.List())
}

func (a *Admin) Get(id string) (ClientView, error) {
	v, ok := a.mgr.View(id)
	if !ok {
		return ClientView{}, clientsdb.ErrNotFound
	}
	return v, nil
}

// Create добавляет клиента; пустой id - сгенерировать.
func (a *Admin) Create(id string, p Patch) (ClientView, error) {
	if id == "" {
		generated, err := NewClientID()
		if err != nil {
			return ClientView{}, err
		}
		id = generated
	} else if !adminIDPattern.MatchString(id) {
		return ClientView{}, fmt.Errorf("%w: id must match %s", ErrInvalid, adminIDPattern)
	}
	now := a.now()
	info := clientsdb.ClientInfo{CreatedAt: now.UTC()}
	if err := p.apply(&info, now); err != nil {
		return ClientView{}, err
	}
	if err := a.db.Create(id, info); err != nil {
		return ClientView{}, err
	}
	return a.Get(id)
}

func (a *Admin) Update(id string, p Patch) (ClientView, error) {
	now := a.now()
	_, err := a.db.Update(id, func(info *clientsdb.ClientInfo) error { return p.apply(info, now) })
	if err != nil {
		return ClientView{}, err
	}
	a.mgr.Enforce()
	return a.Get(id)
}

func (a *Admin) Delete(id string) error {
	if _, ok := a.db.Get(id); !ok {
		return clientsdb.ErrNotFound
	}
	if err := a.db.Remove(id); err != nil {
		return err
	}
	a.mgr.Enforce()
	return nil
}

// ResetUsage обнуляет счётчик трафика клиента.
func (a *Admin) ResetUsage(id string) (ClientView, error) {
	now := a.now().UTC()
	if _, err := a.db.Update(id, func(info *clientsdb.ClientInfo) error { info.UsageResetAt = now; return nil }); err != nil {
		return ClientView{}, err
	}
	return a.Get(id)
}

// ResetDevices снимает привязки устройств клиента.
func (a *Admin) ResetDevices(id string) (ClientView, error) {
	now := a.now().UTC()
	if _, err := a.db.Update(id, func(info *clientsdb.ClientInfo) error { info.DevicesResetAt = now; return nil }); err != nil {
		return ClientView{}, err
	}
	return a.Get(id)
}

func (a *Admin) Stats() Stats {
	return a.mgr.Stats(a.db.List())
}
