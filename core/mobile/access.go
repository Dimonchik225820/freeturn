package mobile

import (
	"context"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/accessquery"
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

// queryRequest - вход QueryAccess: минимум данных для прямого запроса профиля.
type queryRequest struct {
	Peer        string `json:"peer"`
	ClientID    string `json:"client_id"`
	HWID        string `json:"hwid"`
	ObfProfile  string `json:"obf_profile"`
	ObfKey      string `json:"obf_key"`
	ObfTimingMs int    `json:"obf_timing_ms"`
}

// QueryAccess запрашивает у сервера профиль подписки напрямую (без TURN и без VPN) и возвращает JSON
// в формате Snapshot.Access. Отказ сервера (истёк срок, трафик и т.п.) - не ошибка: он приходит в поле
// denied. Ошибка означает, что сервер не ответил за timeoutMs. Пустая строка - сервер ничего не сообщил.
// Вызывать, пока туннель не поднят: сокет не защищён от VPN.
func QueryAccess(requestJSON string, timeoutMs int) (string, error) {
	var req queryRequest
	if err := json.Unmarshal([]byte(requestJSON), &req); err != nil {
		return "", fmt.Errorf("bad request: %w", err)
	}
	var key []byte
	if req.ObfProfile != "" && req.ObfProfile != "none" {
		var err error
		if key, err = hex.DecodeString(req.ObfKey); err != nil {
			return "", fmt.Errorf("bad obf key: %w", err)
		}
	}
	if timeoutMs <= 0 {
		timeoutMs = 8000
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutMs)*time.Millisecond)
	defer cancel()

	profile, err := accessquery.Query(ctx, accessquery.Params{
		Peer:       req.Peer,
		ClientID:   req.ClientID,
		HWID:       req.HWID,
		ObfProfile: req.ObfProfile,
		ObfKey:     key,
		ObfTiming:  time.Duration(req.ObfTimingMs) * time.Millisecond,
	})
	if denial, ok := clientsdb.AsDenial(err); ok {
		return encodeAccess(session.Access{Denial: denial}), nil
	}
	if err != nil {
		return "", err
	}
	return encodeAccess(session.Access{Profile: profile}), nil
}
