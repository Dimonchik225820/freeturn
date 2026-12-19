package clientsdb

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"maps"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// ErrNotFound - клиента с таким ID нет в базе.
var ErrNotFound = errors.New("clientsdb: client not found")

// ErrInvalid - запись клиента не прошла проверку.
var ErrInvalid = errors.New("clientsdb: invalid client")

// ErrExists - клиент с таким ID уже есть в базе.
var ErrExists = errors.New("clientsdb: client already exists")

type Data struct {
	Clients map[string]ClientInfo `json:"clients"`
}

type DB struct {
	mu           sync.RWMutex
	path         string
	data         Data
	lastModified time.Time
}

func New(path string) (*DB, error) {
	db := &DB{
		path: path,
		data: Data{Clients: make(map[string]ClientInfo)},
	}

	if err := db.load(); err != nil {
		if !os.IsNotExist(err) {
			return nil, err
		}
	}

	return db, nil
}

func (db *DB) StartHotReload(ctx context.Context, interval time.Duration) {
	go func() {
		ticker := time.NewTicker(interval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				db.loadIfModified()
			}
		}
	}()
}

func (db *DB) IsAuthorized(clientID string) bool {
	_, ok := db.Get(clientID)
	return ok
}

// Get возвращает копию записи клиента.
func (db *DB) Get(clientID string) (ClientInfo, bool) {
	db.mu.RLock()
	defer db.mu.RUnlock()
	info, ok := db.data.Clients[clientID]
	return info, ok
}

// Add создаёт или заменяет запись клиента, оставляя остальные поля пустыми (без ограничений).
func (db *DB) Add(clientID, comment string) error {
	return db.Put(clientID, ClientInfo{Comment: comment})
}

// Put создаёт или заменяет запись клиента целиком.
func (db *DB) Put(clientID string, info ClientInfo) error {
	if err := info.Validate(); err != nil {
		return fmt.Errorf("%w: %v", ErrInvalid, err)
	}
	db.mu.Lock()
	defer db.mu.Unlock()

	next := Data{Clients: maps.Clone(db.data.Clients)}
	next.Clients[clientID] = info
	return db.save(next)
}

// Create добавляет нового клиента; для существующего ID возвращает ErrExists.
func (db *DB) Create(clientID string, info ClientInfo) error {
	if err := info.Validate(); err != nil {
		return fmt.Errorf("%w: %v", ErrInvalid, err)
	}
	db.mu.Lock()
	defer db.mu.Unlock()

	if _, ok := db.data.Clients[clientID]; ok {
		return ErrExists
	}
	next := Data{Clients: maps.Clone(db.data.Clients)}
	next.Clients[clientID] = info
	return db.save(next)
}

// Update атомарно изменяет запись клиента. Ошибка mutate или Validate отменяет изменение целиком.
func (db *DB) Update(clientID string, mutate func(*ClientInfo) error) (ClientInfo, error) {
	db.mu.Lock()
	defer db.mu.Unlock()

	info, ok := db.data.Clients[clientID]
	if !ok {
		return ClientInfo{}, ErrNotFound
	}
	if err := mutate(&info); err != nil {
		return ClientInfo{}, err
	}
	if err := info.Validate(); err != nil {
		return ClientInfo{}, fmt.Errorf("%w: %v", ErrInvalid, err)
	}
	next := Data{Clients: maps.Clone(db.data.Clients)}
	next.Clients[clientID] = info
	if err := db.save(next); err != nil {
		return ClientInfo{}, err
	}
	return info, nil
}

func (db *DB) Remove(clientID string) error {
	db.mu.Lock()
	defer db.mu.Unlock()

	next := Data{Clients: maps.Clone(db.data.Clients)}
	delete(next.Clients, clientID)
	return db.save(next)
}

func (db *DB) List() map[string]ClientInfo {
	db.mu.RLock()
	defer db.mu.RUnlock()

	return maps.Clone(db.data.Clients)
}

func (db *DB) load() error {
	stat, err := os.Stat(db.path)
	if err != nil {
		return err
	}

	b, err := os.ReadFile(db.path)
	if err != nil {
		return err
	}

	var d Data
	if err := json.Unmarshal(b, &d); err != nil {
		return fmt.Errorf("failed to parse %s: %w", db.path, err)
	}

	if d.Clients == nil {
		d.Clients = make(map[string]ClientInfo)
	}

	db.data = d
	db.lastModified = stat.ModTime()
	return nil
}

func (db *DB) loadIfModified() {
	stat, err := os.Stat(db.path)
	if err != nil {
		return
	}

	db.mu.RLock()
	modTime := db.lastModified
	db.mu.RUnlock()

	if stat.ModTime().After(modTime) {
		db.mu.Lock()
		_ = db.load()
		db.mu.Unlock()
	}
}

// Reload принудительно перечитывает файл с диска; полезно после внешних правок (CLI).
func (db *DB) Reload() error {
	db.mu.Lock()
	defer db.mu.Unlock()
	return db.load()
}

func (db *DB) save(next Data) error {
	b, err := json.MarshalIndent(next, "", "  ")
	if err != nil {
		return err
	}

	// Авторизация меняется только после успешной замены файла.
	if err = WriteFileAtomic(db.path, b); err != nil {
		return err
	}
	db.data = next
	if stat, statErr := os.Stat(db.path); statErr == nil {
		db.lastModified = stat.ModTime()
	}
	return nil
}

// WriteFileAtomic записывает файл с правами 0o600 через временный файл и rename: читатели видят
// либо старое, либо новое содержимое целиком. Файл содержит Client ID - токены авторизации.
func WriteFileAtomic(path string, b []byte) error {
	tmpFile := path + ".tmp"
	err := writeSync(tmpFile, b)
	if err == nil {
		if err = os.Rename(tmpFile, path); err != nil {
			_ = os.Remove(tmpFile)
		}
	}
	if err == nil {
		syncDir(filepath.Dir(path))
	}
	return err
}

func writeSync(path string, b []byte) error {
	f, err := os.OpenFile(path, os.O_WRONLY|os.O_CREATE|os.O_TRUNC, 0o600)
	if err != nil {
		return err
	}
	if _, err = f.Write(b); err == nil {
		err = f.Sync()
	}
	if closeErr := f.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		_ = os.Remove(path)
	}
	return err
}

func syncDir(dir string) {
	d, err := os.Open(dir)
	if err != nil {
		return
	}
	_ = d.Sync()
	_ = d.Close()
}
