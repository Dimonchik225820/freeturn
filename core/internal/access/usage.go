package access

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
)

const usageFileVersion = 1

// UsageRecord - сохраняемый между перезапусками учёт одного клиента. Файлом владеет работающий сервер:
// административные команды меняют только clients.json (см. ClientInfo.UsageResetAt).
type UsageRecord struct {
	Used        uint64    `json:"used"`
	PeriodStart time.Time `json:"period_start,omitzero"`
	// CreatedAt - метка записи клиента, для которой копился учёт: если клиента удалили и создали
	// заново с тем же ID, метка отличается и учёт начинается с нуля.
	CreatedAt        time.Time `json:"created_at,omitzero"`
	UsageResetSeen   time.Time `json:"usage_reset_seen,omitzero"`
	DevicesResetSeen time.Time `json:"devices_reset_seen,omitzero"`
	BoundDevices     []string  `json:"bound_devices,omitempty"`
	LastSeen         time.Time `json:"last_seen,omitzero"`
}

type usageFile struct {
	Version int                    `json:"version"`
	Clients map[string]UsageRecord `json:"clients"`
}

// UsageStore - файл учёта на диске.
type UsageStore struct {
	path string
}

func NewUsageStore(path string) *UsageStore {
	return &UsageStore{path: path}
}

// Load читает учёт; отсутствующий файл - пустой учёт.
func (s *UsageStore) Load() (map[string]UsageRecord, error) {
	b, err := os.ReadFile(s.path)
	if errors.Is(err, os.ErrNotExist) {
		return map[string]UsageRecord{}, nil
	}
	if err != nil {
		return nil, err
	}
	var f usageFile
	if err = json.Unmarshal(b, &f); err != nil {
		return nil, fmt.Errorf("failed to parse %s: %w", s.path, err)
	}
	if f.Clients == nil {
		f.Clients = map[string]UsageRecord{}
	}
	return f.Clients, nil
}

func (s *UsageStore) Save(records map[string]UsageRecord) error {
	b, err := json.MarshalIndent(usageFile{Version: usageFileVersion, Clients: records}, "", "  ")
	if err != nil {
		return err
	}
	return clientsdb.WriteFileAtomic(s.path, b)
}
