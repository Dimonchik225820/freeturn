package clientscli

import (
	"bytes"
	"encoding/json"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/access"
)

var fixedNow = time.Date(2026, time.December, 18, 10, 0, 0, 0, time.UTC)

type harness struct {
	t   *testing.T
	env Env
}

func newHarness(t *testing.T) *harness {
	t.Helper()
	return &harness{t: t, env: Env{ClientsFile: filepath.Join(t.TempDir(), "clients.json"), Now: func() time.Time { return fixedNow }}}
}

func (h *harness) run(args ...string) (code int, stdout, stderr string) {
	h.t.Helper()
	var out, errOut bytes.Buffer
	code = Run(args, h.env, &out, &errOut)
	return code, out.String(), errOut.String()
}

func (h *harness) view(args ...string) access.ClientView {
	h.t.Helper()
	code, out, errOut := h.run(append(args, "--json")...)
	if code != 0 {
		h.t.Fatalf("%v: exit %d: %s", args, code, errOut)
	}
	var v access.ClientView
	if err := json.Unmarshal([]byte(out), &v); err != nil {
		h.t.Fatalf("%v: bad JSON %q: %v", args, out, err)
	}
	return v
}

func TestParseSize(t *testing.T) {
	for in, want := range map[string]uint64{
		"50GB": 50 << 30, "1.5tb": 3 << 39, "500M": 500 << 20, "10 gib": 10 << 30,
		"1024": 1024, "0": 0, "unlimited": 0, "none": 0, "2k": 2048,
	} {
		if got, err := ParseSize(in); err != nil || got != want {
			t.Errorf("ParseSize(%q) = %d/%v, want %d", in, got, err, want)
		}
	}
	for _, in := range []string{"abc", "-5GB", "1e400GB", "99999999999TB", "GB"} {
		if _, err := ParseSize(in); err == nil {
			t.Errorf("ParseSize(%q) must fail", in)
		}
	}
}

func TestFormatSize(t *testing.T) {
	for in, want := range map[uint64]string{0: "0 B", 1023: "1023 B", 1536: "1.50 KB", 5 << 30: "5.00 GB", 3 << 40: "3.00 TB"} {
		if got := FormatSize(in); got != want {
			t.Errorf("FormatSize(%d) = %q, want %q", in, got, want)
		}
	}
}

func TestAddWithPolicyAndShow(t *testing.T) {
	h := newHarness(t)
	v := h.view("add", "--name", "Alice", "--days", "30", "--traffic", "50GB", "--reset", "monthly", "--devices", "2", "--bind")
	if len(v.ID) != 32 || v.Name != "Alice" || v.TrafficLimit != 50<<30 || v.MaxDevices != 2 || !v.BindDevices || v.DaysLeft == nil || *v.DaysLeft != 30 {
		t.Fatalf("added = %+v", v)
	}
	if got := h.view("show", v.ID); got.ID != v.ID || got.Status != access.StatusActive {
		t.Fatalf("show = %+v", got)
	}
}

func TestLegacyPositionalAdd(t *testing.T) {
	h := newHarness(t)
	code, out, errOut := h.run("add", "my-client", "Комментарий")
	if code != 0 || !strings.Contains(out, "Client my-client added successfully") {
		t.Fatalf("exit %d out=%q err=%q", code, out, errOut)
	}
	if v := h.view("show", "my-client"); v.Comment != "Комментарий" || v.TrafficLimit != 0 || v.MaxDevices != 0 {
		t.Fatalf("legacy add = %+v", v)
	}
}

func TestSetExtendEnableDisable(t *testing.T) {
	h := newHarness(t)
	id := h.view("add", "--days", "10", "--traffic", "1GB").ID

	v := h.view("set", id, "--traffic", "2GB", "--name", "Bob", "--comment", "vip")
	if v.TrafficLimit != 2<<30 || v.Name != "Bob" || v.Comment != "vip" {
		t.Fatalf("set = %+v", v)
	}
	if v = h.view("extend", id, "15"); *v.DaysLeft != 25 {
		t.Fatalf("extend = %+v", v)
	}
	if v = h.view("disable", id); v.Status != access.StatusDisabled {
		t.Fatalf("disable = %+v", v)
	}
	if v = h.view("enable", id); v.Status != access.StatusActive {
		t.Fatalf("enable = %+v", v)
	}
	if v = h.view("set", id, "--expires", "never", "--traffic", "unlimited"); v.ExpiresAt != nil || v.TrafficLimit != 0 {
		t.Fatalf("clear = %+v", v)
	}
	if v = h.view("set", id, "--traffic", "1GB", "--reset", "weekly"); v.ResetPeriod != "weekly" {
		t.Fatalf("reset period = %+v", v)
	}
	if v = h.view("set", id, "--reset", "none"); v.ResetPeriod != "" {
		t.Fatalf("reset none = %+v", v)
	}
}

func TestResetCommands(t *testing.T) {
	h := newHarness(t)
	id := h.view("add", "--traffic", "1GB", "--devices", "1", "--bind").ID
	for _, cmd := range []string{"reset-usage", "reset-devices"} {
		if v := h.view(cmd, id); v.ID != id {
			t.Fatalf("%s = %+v", cmd, v)
		}
	}
}

func TestListAndRemove(t *testing.T) {
	h := newHarness(t)
	a := h.view("add", "--name", "Zed").ID
	h.view("add", "--name", "Amy")

	code, out, _ := h.run("list")
	if code != 0 || !strings.Contains(out, "Found 2 clients") || strings.Index(out, "Amy") > strings.Index(out, "Zed") {
		t.Fatalf("list = %q", out)
	}
	code, out, _ = h.run("list", "--json")
	var body struct{ Clients []access.ClientView }
	if code != 0 || json.Unmarshal([]byte(out), &body) != nil || len(body.Clients) != 2 {
		t.Fatalf("list json = %q", out)
	}
	if code, out, _ = h.run("remove", a); code != 0 || !strings.Contains(out, "removed successfully") {
		t.Fatalf("remove = %d %q", code, out)
	}
	if code, _, errOut := h.run("show", a); code != 1 || !strings.Contains(errOut, "not found") {
		t.Fatalf("show removed = %d %q", code, errOut)
	}
}

func TestErrors(t *testing.T) {
	h := newHarness(t)
	id := h.view("add").ID
	for name, args := range map[string][]string{
		"unknown command":  {"frobnicate"},
		"bad traffic":      {"set", id, "--traffic", "lots"},
		"bad days":         {"add", "--days", "-3"},
		"bad reset":        {"set", id, "--traffic", "1GB", "--reset", "yearly"},
		"extend unlimited": {"extend", id, "5"},
		"missing id":       {"show"},
		"bad flag":         {"set", id, "--nope"},
		"too many args":    {"add", "a", "b", "c"},
	} {
		if code, _, errOut := h.run(args...); code != 1 || errOut == "" {
			t.Errorf("%s: exit %d stderr %q", name, code, errOut)
		}
	}
	code, _, errOut := h.run("show", "missing", "--json")
	var body struct{ Error struct{ Code string } }
	if code != 1 || json.Unmarshal([]byte(errOut), &body) != nil || body.Error.Code != "not_found" {
		t.Fatalf("json error = %d %q", code, errOut)
	}
	if code, _, errOut = h.run(); code != 2 || !strings.Contains(errOut, "Usage") {
		t.Fatalf("no args = %d %q", code, errOut)
	}
}

func TestTokenIsLongAndRandom(t *testing.T) {
	h := newHarness(t)
	_, a, _ := h.run("token")
	_, b, _ := h.run("token")
	a, b = strings.TrimSpace(a), strings.TrimSpace(b)
	if len(a) != 64 || a == b {
		t.Fatalf("tokens %q %q", a, b)
	}
}

func TestDefaultUsageFile(t *testing.T) {
	if got := DefaultUsageFile("/etc/ftp/clients.json"); got != "/etc/ftp/clients.usage.json" {
		t.Fatalf("got %q", got)
	}
}
