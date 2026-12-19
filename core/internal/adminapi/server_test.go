package adminapi

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/samosvalishe/free-turn-proxy/internal/access"
	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
)

const token = "0123456789abcdef0123456789abcdef0123"

func newServer(t *testing.T) http.Handler {
	t.Helper()
	dir := t.TempDir()
	db, err := clientsdb.New(filepath.Join(dir, "clients.json"))
	if err != nil {
		t.Fatal(err)
	}
	mgr, err := access.NewManager(db, access.NewUsageStore(filepath.Join(dir, "usage.json")), access.Options{})
	if err != nil {
		t.Fatal(err)
	}
	s, err := New(access.NewAdmin(db, mgr), token, nil)
	if err != nil {
		t.Fatal(err)
	}
	return s.Handler()
}

func do(t *testing.T, h http.Handler, method, path, body string, auth string) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(method, path, strings.NewReader(body))
	if auth != "" {
		req.Header.Set("Authorization", auth)
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func decode[T any](t *testing.T, rec *httptest.ResponseRecorder) T {
	t.Helper()
	var v T
	if err := json.Unmarshal(rec.Body.Bytes(), &v); err != nil {
		t.Fatalf("decode %q: %v", rec.Body.String(), err)
	}
	return v
}

func TestAuthRequired(t *testing.T) {
	h := newServer(t)
	for _, auth := range []string{"", "Bearer wrong", "Basic " + token, "Bearer", token} {
		if rec := do(t, h, "GET", "/v1/clients", "", auth); rec.Code != http.StatusUnauthorized {
			t.Errorf("auth %q: status %d", auth, rec.Code)
		}
	}
	if rec := do(t, h, "GET", "/v1/healthz", "", ""); rec.Code != http.StatusOK {
		t.Errorf("healthz status %d", rec.Code)
	}
	if rec := do(t, h, "GET", "/v1/clients", "", "bearer "+token); rec.Code != http.StatusOK {
		t.Errorf("valid token (case-insensitive scheme): %d", rec.Code)
	}
}

func TestClientLifecycle(t *testing.T) {
	h := newServer(t)
	auth := "Bearer " + token

	rec := do(t, h, "POST", "/v1/clients", `{"name":"Alice","traffic_limit":5368709120,"reset_period":"monthly","max_devices":2,"extend_days":null}`, auth)
	if rec.Code != http.StatusCreated {
		t.Fatalf("create: %d %s", rec.Code, rec.Body)
	}
	view := decode[access.ClientView](t, rec)
	if len(view.ID) != 32 || view.Name != "Alice" || view.TrafficLimit != 5<<30 || view.MaxDevices != 2 {
		t.Fatalf("view = %+v", view)
	}

	rec = do(t, h, "PATCH", "/v1/clients/"+view.ID, `{"expires_at":"2099-01-01T00:00:00Z","disabled":true}`, auth)
	if rec.Code != http.StatusOK {
		t.Fatalf("patch: %d %s", rec.Code, rec.Body)
	}
	if v := decode[access.ClientView](t, rec); v.Status != access.StatusDisabled || v.ExpiresAt == nil {
		t.Fatalf("patched = %+v", v)
	}

	rec = do(t, h, "POST", "/v1/clients/"+view.ID, `{"disabled":false}`, auth)
	if rec.Code != http.StatusOK {
		t.Fatalf("post update: %d %s", rec.Code, rec.Body)
	}
	if v := decode[access.ClientView](t, rec); v.Disabled {
		t.Fatalf("post update did not apply: %+v", v)
	}

	rec = do(t, h, "POST", "/v1/clients/"+view.ID+"/reset-usage", "", auth)
	if rec.Code != http.StatusOK {
		t.Fatalf("reset-usage: %d", rec.Code)
	}
	rec = do(t, h, "POST", "/v1/clients/"+view.ID+"/reset-devices", "", auth)
	if rec.Code != http.StatusOK {
		t.Fatalf("reset-devices: %d", rec.Code)
	}

	rec = do(t, h, "GET", "/v1/clients", "", auth)
	if list := decode[struct{ Clients []access.ClientView }](t, rec); len(list.Clients) != 1 {
		t.Fatalf("list = %s", rec.Body)
	}
	if rec = do(t, h, "GET", "/v1/stats", "", auth); decode[access.Stats](t, rec).Clients != 1 {
		t.Fatalf("stats = %s", rec.Body)
	}

	if rec = do(t, h, "DELETE", "/v1/clients/"+view.ID, "", auth); rec.Code != http.StatusNoContent {
		t.Fatalf("delete: %d", rec.Code)
	}
	if rec = do(t, h, "GET", "/v1/clients/"+view.ID, "", auth); rec.Code != http.StatusNotFound {
		t.Fatalf("get deleted: %d", rec.Code)
	}
}

func TestErrorMapping(t *testing.T) {
	h := newServer(t)
	auth := "Bearer " + token
	for name, tc := range map[string]struct {
		method, path, body string
		status             int
	}{
		"missing client":     {"GET", "/v1/clients/nope", "", http.StatusNotFound},
		"patch missing":      {"PATCH", "/v1/clients/nope", `{}`, http.StatusNotFound},
		"unknown field":      {"POST", "/v1/clients", `{"bogus":1}`, http.StatusBadRequest},
		"malformed":          {"POST", "/v1/clients", `{`, http.StatusBadRequest},
		"trailing data":      {"POST", "/v1/clients", `{} {}`, http.StatusBadRequest},
		"bad date":           {"POST", "/v1/clients", `{"expires_at":"soon"}`, http.StatusBadRequest},
		"bad period":         {"POST", "/v1/clients", `{"traffic_limit":1,"reset_period":"yearly"}`, http.StatusBadRequest},
		"bad id":             {"POST", "/v1/clients", `{"id":"a b"}`, http.StatusBadRequest},
		"oversized body":     {"POST", "/v1/clients", `{"name":"` + strings.Repeat("a", maxBodyLen) + `"}`, http.StatusRequestEntityTooLarge},
		"method not allowed": {"PUT", "/v1/clients", "", http.StatusMethodNotAllowed},
	} {
		if rec := do(t, h, tc.method, tc.path, tc.body, auth); rec.Code != tc.status {
			t.Errorf("%s: status %d, want %d (%s)", name, rec.Code, tc.status, rec.Body)
		}
	}
	if rec := do(t, h, "POST", "/v1/clients", `{"id":"dup"}`, auth); rec.Code != http.StatusCreated {
		t.Fatal(rec.Body)
	}
	if rec := do(t, h, "POST", "/v1/clients", `{"id":"dup"}`, auth); rec.Code != http.StatusConflict {
		t.Fatalf("duplicate: %d", rec.Code)
	}
}

func TestLoadToken(t *testing.T) {
	dir := t.TempDir()
	good, short := filepath.Join(dir, "good"), filepath.Join(dir, "short")
	_ = os.WriteFile(good, []byte("  "+token+"\n"), 0o600)
	_ = os.WriteFile(short, []byte("abc"), 0o600)
	if got, err := LoadToken(good); err != nil || got != token {
		t.Fatalf("good = %q/%v", got, err)
	}
	if _, err := LoadToken(short); err == nil {
		t.Fatal("short token accepted")
	}
	if _, err := LoadToken(filepath.Join(dir, "none")); err == nil {
		t.Fatal("missing file accepted")
	}
}

func TestCheckListenConfig(t *testing.T) {
	for _, tc := range []struct {
		c  ListenConfig
		ok bool
	}{
		{ListenConfig{Addr: "127.0.0.1:8080"}, true},
		{ListenConfig{Addr: "[::1]:8080"}, true},
		{ListenConfig{Addr: "localhost:8080"}, true},
		{ListenConfig{Addr: "0.0.0.0:8443"}, false},
		{ListenConfig{Addr: ":8443"}, false},
		{ListenConfig{Addr: "0.0.0.0:8443", CertFile: "c", KeyFile: "k"}, true},
		{ListenConfig{Addr: "127.0.0.1:8080", CertFile: "c"}, false},
		{ListenConfig{Addr: "nonsense"}, false},
	} {
		if err := CheckListenConfig(tc.c); (err == nil) != tc.ok {
			t.Errorf("%+v: err = %v, want ok=%t", tc.c, err, tc.ok)
		}
	}
}

func TestShortTokenRejectedByNew(t *testing.T) {
	if _, err := New(nil, "short", nil); err == nil {
		t.Fatal("short token accepted")
	}
}
