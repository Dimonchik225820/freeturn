package clientsdb

import (
	"errors"
	"net"
	"testing"
	"time"
)

const testHWID = "0123456789abcdef0123456789abcdef"

func TestHelloRoundTripCarriesHWIDAndProfile(t *testing.T) {
	client, server := pipe()
	want := &Profile{Name: "alice", ExpiresAt: 1800000000, TrafficLimit: 50 << 30, TrafficUsed: 7, MaxDevices: 2, ActiveDevices: 1, ServerTime: 1700000000}

	type result struct {
		profile *Profile
		err     error
	}
	done := make(chan result, 1)
	go func() {
		p, err := WriteClientID(t.Context(), client, Hello{ID: testID, Mode: ModeUDP, HWID: testHWID})
		done <- result{p, err}
	}()

	var got Hello
	h, _, err := AcceptClientID(server, func(h Hello) (*Profile, error) {
		got = h
		return want, nil
	})
	if err != nil || h != got || got.HWID != testHWID || got.ID != testID || got.Mode != ModeUDP {
		t.Fatalf("accept = %+v/%v", got, err)
	}
	res := <-done
	if res.err != nil || res.profile == nil || *res.profile != *want {
		t.Fatalf("client got %+v/%v, want %+v", res.profile, res.err, want)
	}
}

func TestDenialReachesClientWithReasonAndProfile(t *testing.T) {
	client, server := pipe()
	profile := &Profile{ExpiresAt: 1700000000, ServerTime: 1700000100}
	go func() {
		_, _, _ = AcceptClientID(server, func(Hello) (*Profile, error) {
			return nil, &Denial{Reason: ReasonExpired, Profile: profile}
		})
	}()

	_, err := WriteClientID(t.Context(), client, Hello{ID: testID, Mode: ModeUDP})
	var denial *Denial
	if !errors.As(err, &denial) {
		t.Fatalf("err = %v, want *Denial", err)
	}
	if denial.Reason != ReasonExpired || denial.Profile == nil || denial.Profile.ExpiresAt != profile.ExpiresAt {
		t.Fatalf("denial = %+v", denial)
	}
}

// Потеря единственного NAK: ретрансмит записи получает отказ повторно, а не «сервер устарел».
func TestDenialSurvivesLostNak(t *testing.T) {
	client, server := pipe()
	go func() {
		_, _, _ = AcceptClientID(&dropWrites{Conn: server, n: 1}, func(Hello) (*Profile, error) {
			return nil, &Denial{Reason: ReasonTrafficExhausted}
		})
	}()

	_, err := WriteClientID(t.Context(), client, Hello{ID: testID, Mode: ModeUDP})
	var denial *Denial
	if !errors.As(err, &denial) || denial.Reason != ReasonTrafficExhausted {
		t.Fatalf("err = %v, want traffic_exhausted denial", err)
	}
}

// Клиент протокола v2 ждёт ровно один байт подтверждения и не знает про профиль и NAK.
func TestV2ClientGetsSingleByteAck(t *testing.T) {
	client, server := pipe()
	rec := append([]byte{byte(len(testID))}, testID...)
	rec = append(rec, ModeUDP, idVersionAck)
	if _, err := client.Write(rec); err != nil {
		t.Fatal(err)
	}
	_, _, err := AcceptClientID(server, func(Hello) (*Profile, error) { return &Profile{TrafficUsed: 1}, nil })
	if err != nil {
		t.Fatal(err)
	}
	_ = client.SetReadDeadline(time.Now().Add(time.Second))
	buf := make([]byte, 64)
	n, err := client.Read(buf)
	if err != nil || n != 1 || buf[0] != idAck {
		t.Fatalf("v2 client read %d bytes %v err=%v, want single ack", n, buf[:n], err)
	}
}

func TestV2ClientDenialIsSilent(t *testing.T) {
	client, server := pipe()
	rec := append([]byte{byte(len(testID))}, testID...)
	rec = append(rec, ModeUDP, idVersionAck)
	if _, err := client.Write(rec); err != nil {
		t.Fatal(err)
	}
	_, _, err := AcceptClientID(server, func(Hello) (*Profile, error) { return nil, &Denial{Reason: ReasonExpired} })
	if err == nil {
		t.Fatal("expected denial error")
	}
	_ = client.SetReadDeadline(time.Now().Add(100 * time.Millisecond))
	if n, err := client.Read(make([]byte, 8)); err == nil {
		t.Fatalf("v2 client got %d bytes of NAK", n)
	}
}

func TestMalformedHWIDRejected(t *testing.T) {
	client, server := pipe()
	rec := helloRecord(Hello{ID: testID, Mode: ModeUDP, HWID: "bad hwid!"})
	if _, err := client.Write(rec); err != nil {
		t.Fatal(err)
	}
	if _, _, err := AcceptClientID(server, func(Hello) (*Profile, error) { return nil, nil }); err == nil {
		t.Fatal("malformed HWID accepted")
	}
}

func TestHashHWID(t *testing.T) {
	if HashHWID("  ") != "" {
		t.Fatal("blank input must give empty HWID")
	}
	a, b := HashHWID("android-id-1"), HashHWID("android-id-2")
	if a == b || a != HashHWID(" android-id-1 ") || !ValidHWID(a) || len(a) != 32 {
		t.Fatalf("unexpected hashes %q %q", a, b)
	}
}

func TestResetPeriodWindows(t *testing.T) {
	at := time.Date(2026, time.December, 17, 15, 4, 5, 0, time.UTC) // четверг
	for _, tc := range []struct {
		period      ResetPeriod
		start, next time.Time
	}{
		{ResetDaily, time.Date(2026, 12, 17, 0, 0, 0, 0, time.UTC), time.Date(2026, 12, 18, 0, 0, 0, 0, time.UTC)},
		{ResetWeekly, time.Date(2026, 12, 14, 0, 0, 0, 0, time.UTC), time.Date(2026, 12, 21, 0, 0, 0, 0, time.UTC)},
		{ResetMonthly, time.Date(2026, 12, 1, 0, 0, 0, 0, time.UTC), time.Date(2027, 1, 1, 0, 0, 0, 0, time.UTC)},
		{ResetNever, time.Time{}, time.Time{}},
	} {
		if got := tc.period.WindowStart(at); !got.Equal(tc.start) {
			t.Errorf("%q start = %v, want %v", tc.period, got, tc.start)
		}
		if got := tc.period.NextReset(at); !got.Equal(tc.next) {
			t.Errorf("%q next = %v, want %v", tc.period, got, tc.next)
		}
	}
}

func TestClientInfoValidate(t *testing.T) {
	for name, info := range map[string]ClientInfo{
		"bind without limit":    {BindDevices: true},
		"reset without traffic": {ResetPeriod: ResetMonthly},
		"unknown period":        {ResetPeriod: "yearly", TrafficLimit: 1},
		"negative devices":      {MaxDevices: -1},
		"too many devices":      {MaxDevices: 5000},
		"name too long":         {Name: string(make([]rune, 65))},
		"comment too long":      {Comment: string(make([]rune, 257))},
	} {
		if info.Validate() == nil {
			t.Errorf("%s: expected validation error", name)
		}
	}
	ok := ClientInfo{Name: "ok", TrafficLimit: 1, ResetPeriod: ResetWeekly, MaxDevices: 3, BindDevices: true}
	if err := ok.Validate(); err != nil {
		t.Fatalf("valid info rejected: %v", err)
	}
}

func TestLegacyClientsFileLoadsAsUnlimited(t *testing.T) {
	path := t.TempDir() + "/clients.json"
	if err := writeSync(path, []byte(`{"clients":{"old":{"comment":"legacy"}}}`)); err != nil {
		t.Fatal(err)
	}
	db, err := New(path)
	if err != nil {
		t.Fatal(err)
	}
	info, ok := db.Get("old")
	if !ok || info.Comment != "legacy" || info.TrafficLimit != 0 || info.MaxDevices != 0 || !info.ExpiresAt.IsZero() || info.Disabled {
		t.Fatalf("legacy entry = %+v/%v", info, ok)
	}
}

func TestDBUpdateAndCreate(t *testing.T) {
	db, err := New(t.TempDir() + "/clients.json")
	if err != nil {
		t.Fatal(err)
	}
	if err = db.Create("a", ClientInfo{Name: "A"}); err != nil {
		t.Fatal(err)
	}
	if err = db.Create("a", ClientInfo{}); !errors.Is(err, ErrExists) {
		t.Fatalf("duplicate create err = %v", err)
	}
	info, err := db.Update("a", func(c *ClientInfo) error { c.TrafficLimit = 10; return nil })
	if err != nil || info.TrafficLimit != 10 || info.Name != "A" {
		t.Fatalf("update = %+v/%v", info, err)
	}
	if _, err = db.Update("a", func(c *ClientInfo) error { c.BindDevices = true; return nil }); err == nil {
		t.Fatal("invalid update accepted")
	}
	if got, _ := db.Get("a"); got.BindDevices {
		t.Fatal("invalid update leaked into the database")
	}
	if _, err = db.Update("missing", func(*ClientInfo) error { return nil }); !errors.Is(err, ErrNotFound) {
		t.Fatalf("missing update err = %v", err)
	}
}

var _ net.Conn = (*ackedConn)(nil)
