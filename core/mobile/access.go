package mobile

import (
	"encoding/json"

	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
	"github.com/samosvalishe/free-turn-proxy/internal/session"
)

// accessDTO - JSON-представление доступа для UI.
// Контракт: {"profile":{...}, "denied":{"reason":"expired","code":3,"profile":{...}}};
// пустая строка - сервер ещё не сообщал о доступе (или это старый сервер).
type accessDTO struct {
	Profile *clientsdb.Profile `json:"profile,omitempty"`
	Denied  *deniedDTO         `json:"denied,omitempty"`
}

type deniedDTO struct {
	Reason  string             `json:"reason"`
	Code    int                `json:"code"`
	Profile *clientsdb.Profile `json:"profile,omitempty"`
}

// encodeAccess сериализует состояние доступа; "" если сообщать нечего.
func encodeAccess(a session.Access) string {
	if a.Profile == nil && a.Denial == nil {
		return ""
	}
	dto := accessDTO{Profile: a.Profile}
	if d := a.Denial; d != nil {
		dto.Denied = &deniedDTO{Reason: d.Reason.String(), Code: int(d.Reason), Profile: d.Profile}
	}
	b, err := json.Marshal(dto)
	if err != nil {
		return ""
	}
	return string(b)
}
