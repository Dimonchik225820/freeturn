// Package accessquery запрашивает у сервера профиль подписки напрямую, без TURN и без открытия сессии.
package accessquery

import (
	"context"
	"errors"
	"fmt"
	"net"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
	"github.com/samosvalishe/free-turn-proxy/internal/transport/dtlsdial"
	"github.com/samosvalishe/free-turn-proxy/internal/wire"
	"github.com/samosvalishe/free-turn-proxy/internal/wire/shape"
)

// Params - данные клиента, нужные для рукопожатия с сервером.
type Params struct {
	// Peer - адрес сервера host:port.
	Peer     string
	ClientID string
	// HWID - сырой идентификатор устройства; на сервер уходит его хеш. Пусто - без HWID.
	HWID       string
	ObfProfile string
	ObfKey     []byte
	ObfTiming  time.Duration
}

// Query выполняет DTLS-рукопожатие с сервером и возвращает профиль подписки. Отказ сервера приходит
// ошибкой *clientsdb.Denial (с профилем, если сервер его приложил). Профиль nil - сервер открытый или
// старый и ничего не сообщил.
func Query(ctx context.Context, p Params) (*clientsdb.Profile, error) {
	if p.ClientID == "" {
		return nil, errors.New("accessquery: empty client id")
	}
	peer, err := resolvePeer(ctx, p.Peer)
	if err != nil {
		return nil, fmt.Errorf("resolve peer: %w", err)
	}
	codec, err := wire.NewClientCodec(p.ObfProfile, p.ObfKey)
	if err != nil {
		return nil, fmt.Errorf("obf init: %w", err)
	}

	network := "udp6"
	if peer.IP.To4() != nil {
		network = "udp4"
	}
	pc, err := net.ListenPacket(network, ":0")
	if err != nil {
		return nil, fmt.Errorf("listen udp: %w", err)
	}
	defer func() { _ = pc.Close() }()

	relay := shape.WrapPacketConn(pc, p.ObfTiming)
	wrapped := &wire.RelayPacketConn{Relay: relay, Peer: peer, Codec: codec}
	dialer := &dtlsdial.Dialer{}
	conn, err := dialer.Dial(ctx, wrapped, peer)
	if err != nil {
		return nil, fmt.Errorf("dtls handshake: %w", err)
	}
	defer func() { _ = conn.Close() }()

	hello := clientsdb.Hello{ID: p.ClientID, Mode: clientsdb.ModeQuery, HWID: clientsdb.HashHWID(p.HWID)}
	return clientsdb.WriteClientID(ctx, conn, hello)
}

func resolvePeer(ctx context.Context, raw string) (*net.UDPAddr, error) {
	host, portStr, err := net.SplitHostPort(raw)
	if err != nil {
		return nil, err
	}
	port, err := net.DefaultResolver.LookupPort(ctx, "udp", portStr)
	if err != nil {
		return nil, err
	}
	if ip := net.ParseIP(host); ip != nil {
		return &net.UDPAddr{IP: ip, Port: port}, nil
	}
	ips, err := net.DefaultResolver.LookupIPAddr(ctx, host)
	if err != nil {
		return nil, err
	}
	if len(ips) == 0 {
		return nil, fmt.Errorf("no IP addresses for %q", host)
	}
	return &net.UDPAddr{IP: ips[0].IP, Port: port, Zone: ips[0].Zone}, nil
}
