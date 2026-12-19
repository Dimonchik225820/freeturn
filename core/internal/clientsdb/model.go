package clientsdb

import (
	"errors"
	"fmt"
	"time"
	"unicode/utf8"
)

// ResetPeriod задаёт, как часто обнуляется счётчик трафика клиента (границы - по UTC).
type ResetPeriod string

const (
	ResetNever   ResetPeriod = ""
	ResetDaily   ResetPeriod = "daily"
	ResetWeekly  ResetPeriod = "weekly"
	ResetMonthly ResetPeriod = "monthly"
)

func (p ResetPeriod) Valid() bool {
	switch p {
	case ResetNever, ResetDaily, ResetWeekly, ResetMonthly:
		return true
	default:
		return false
	}
}

// WindowStart возвращает начало окна учёта, в которое попадает t. Для ResetNever - нулевое время.
// Неделя начинается в понедельник.
func (p ResetPeriod) WindowStart(t time.Time) time.Time {
	t = t.UTC()
	day := time.Date(t.Year(), t.Month(), t.Day(), 0, 0, 0, 0, time.UTC)
	switch p {
	case ResetDaily:
		return day
	case ResetWeekly:
		offset := (int(day.Weekday()) + 6) % 7
		return day.AddDate(0, 0, -offset)
	case ResetMonthly:
		return time.Date(t.Year(), t.Month(), 1, 0, 0, 0, 0, time.UTC)
	default:
		return time.Time{}
	}
}

// NextReset возвращает момент следующего обнуления счётчика; для ResetNever - нулевое время.
func (p ResetPeriod) NextReset(t time.Time) time.Time {
	start := p.WindowStart(t)
	switch p {
	case ResetDaily:
		return start.AddDate(0, 0, 1)
	case ResetWeekly:
		return start.AddDate(0, 0, 7)
	case ResetMonthly:
		return start.AddDate(0, 1, 0)
	default:
		return time.Time{}
	}
}

const (
	maxNameLen    = 64
	maxCommentLen = 256
	maxDevices    = 1000
)

// ClientInfo - запись клиента в clients.json. Нулевое значение поля означает «без ограничения»,
// поэтому файлы прежнего формата (только comment) читаются как безлимитные клиенты.
type ClientInfo struct {
	Comment string `json:"comment,omitempty"`
	Name    string `json:"name,omitempty"`
	// Disabled блокирует вход без удаления записи и накопленного учёта.
	Disabled  bool      `json:"disabled,omitempty"`
	CreatedAt time.Time `json:"created_at,omitzero"`
	// ExpiresAt - момент окончания подписки; нулевое время - бессрочно.
	ExpiresAt time.Time `json:"expires_at,omitzero"`
	// TrafficLimit - лимит трафика за окно учёта в байтах (0 - без лимита).
	TrafficLimit uint64      `json:"traffic_limit,omitempty"`
	ResetPeriod  ResetPeriod `json:"reset_period,omitempty"`
	// MaxDevices - число устройств (0 - без лимита). Устройство - уникальный HWID.
	MaxDevices int `json:"max_devices,omitempty"`
	// BindDevices закрепляет за клиентом первые MaxDevices увиденных HWID; иначе лимит считается
	// по одновременно активным устройствам.
	BindDevices bool `json:"bind_devices,omitempty"`
	// UsageResetAt и DevicesResetAt - метки команд администратора: сервер применяет сброс счётчика
	// трафика и привязок устройств, когда видит метку новее применённой. Так CLI и API не пишут
	// в файл учёта, которым владеет работающий сервер.
	UsageResetAt   time.Time `json:"usage_reset_at,omitzero"`
	DevicesResetAt time.Time `json:"devices_reset_at,omitzero"`
}

// Validate проверяет значения, заданные администратором.
func (c ClientInfo) Validate() error {
	switch {
	case utf8.RuneCountInString(c.Name) > maxNameLen:
		return fmt.Errorf("name longer than %d characters", maxNameLen)
	case utf8.RuneCountInString(c.Comment) > maxCommentLen:
		return fmt.Errorf("comment longer than %d characters", maxCommentLen)
	case !c.ResetPeriod.Valid():
		return fmt.Errorf("unknown reset period %q", c.ResetPeriod)
	case c.MaxDevices < 0 || c.MaxDevices > maxDevices:
		return fmt.Errorf("max devices must be in 0..%d", maxDevices)
	case c.BindDevices && c.MaxDevices == 0:
		return errors.New("bind devices requires a max devices limit")
	case c.ResetPeriod != ResetNever && c.TrafficLimit == 0:
		return errors.New("reset period requires a traffic limit")
	}
	return nil
}
