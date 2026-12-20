package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"log"
	"net"
	"os"
	"sync"
	"time"

	"github.com/pion/dtls/v3"
	"github.com/samosvalishe/free-turn-proxy/internal/access"
	"github.com/samosvalishe/free-turn-proxy/internal/adminapi"
	"github.com/samosvalishe/free-turn-proxy/internal/clientscli"
	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
	"github.com/samosvalishe/free-turn-proxy/internal/config"
	"github.com/samosvalishe/free-turn-proxy/internal/logx"
	"github.com/samosvalishe/free-turn-proxy/internal/proxy/bond"
	"github.com/samosvalishe/free-turn-proxy/internal/proxy/tcpserver"
	"github.com/samosvalishe/free-turn-proxy/internal/proxy/udpserver"
	"github.com/samosvalishe/free-turn-proxy/internal/safego"
	"github.com/samosvalishe/free-turn-proxy/internal/shutdown"
	"github.com/samosvalishe/free-turn-proxy/internal/transport/dtlsdial"
	"github.com/samosvalishe/free-turn-proxy/internal/wire"
	"github.com/samosvalishe/free-turn-proxy/internal/wire/rtpopus"
)

// version is populated at build time via -ldflags "-X main.version=...".
var version = "dev"

func main() {
	if len(os.Args) >= 2 && os.Args[1] == "clients" {
		os.Exit(runClientsCommand(os.Args[2:]))
	}

	cfg, err := config.ParseServer(os.Args[1:], os.Stderr)
	if err != nil {
		if errors.Is(err, flag.ErrHelp) {
			os.Exit(0)
		}
		log.Fatalf("%v", err)
	}
	logger := logx.New(cfg.Log.Debug)
	logger.Infof("Free Turn Proxy server version=%s", version)

	if cfg.Obf.GenKey {
		key, gerr := rtpopus.GenKeyHex()
		if gerr != nil {
			logger.Errorf("gen-obf-key: %v", gerr)
			os.Exit(1)
		}
		fmt.Println(key)
		return
	}

	ctx, stop := shutdown.Watch(context.Background(), logger)
	defer stop()

	addr, err := net.ResolveUDPAddr("udp", cfg.Proxy.Listen)
	if err != nil {
		logger.Errorf("resolve listen addr: %v", err)
		os.Exit(1)
	}
	logger.Infof("Starting server listen=%s connect=%s obf-profile=%s",
		cfg.Proxy.Listen, cfg.Proxy.Connect, cfg.Obf.Profile)
	if !cfg.Obf.Enabled() {
		logger.Warnf("running with -obf-profile=none: any client reaching %s can relay to %s (no shared-key auth)", cfg.Proxy.Listen, cfg.Proxy.Connect)
	}

	listener, err := listen(cfg, addr, logger)
	if err != nil {
		logger.Errorf("%v", err)
		os.Exit(1)
	}
	context.AfterFunc(ctx, func() {
		if err := listener.Close(); err != nil {
			logger.Errorf("listener close: %v", err)
		}
	})

	logger.Infof("Listening on %s", cfg.Proxy.Listen)

	gate, shutdownGate, err := startAccess(ctx, logger, cfg)
	if err != nil {
		logger.Errorf("%v", err)
		os.Exit(1)
	}

	serve(ctx, logger, listener, gate, cfg)
	shutdownGate()
}

// startAccess поднимает авторизацию клиентов: базу, учёт трафика и REST API. Без -clients-file
// сервер открытый: gate == nil, ограничений и учёта нет. shutdown сохраняет учёт и вызывается
// после остановки сессий.
func startAccess(ctx context.Context, logger logx.Logger, cfg *config.Server) (gate *access.Manager, shutdown func(), err error) {
	if cfg.ClientsFile == "" {
		return nil, func() {}, nil
	}
	db, err := clientsdb.New(cfg.ClientsFile)
	if err != nil {
		return nil, nil, fmt.Errorf("failed to open clients-file: %w", err)
	}
	db.StartHotReload(ctx, 10*time.Second)

	usageFile := cfg.UsageFile
	if usageFile == "" {
		usageFile = clientscli.DefaultUsageFile(cfg.ClientsFile)
	}
	mgr, err := access.NewManager(db, access.NewUsageStore(usageFile), access.Options{Logger: logger})
	if err != nil {
		return nil, nil, fmt.Errorf("failed to open usage-file: %w", err)
	}

	var apiServer *adminapi.Server
	var apiCfg adminapi.ListenConfig
	if cfg.API.Enabled() {
		apiCfg = adminapi.ListenConfig{Addr: cfg.API.Listen, CertFile: cfg.API.TLSCert, KeyFile: cfg.API.TLSKey}
		if err = adminapi.CheckListenConfig(apiCfg); err != nil {
			return nil, nil, err
		}
		token, tokenErr := adminapi.LoadToken(cfg.API.TokenFile)
		if tokenErr != nil {
			return nil, nil, tokenErr
		}
		if apiServer, err = adminapi.New(access.NewAdmin(db, mgr), token, logger); err != nil {
			return nil, nil, err
		}
	}

	// Менеджер живёт дольше сессий: финальное сохранение учёта - после их завершения.
	runCtx, stopRun := context.WithCancel(context.Background())
	var wg sync.WaitGroup
	wg.Go(func() { mgr.Run(runCtx, 0, 0) })
	if apiServer != nil {
		wg.Go(func() {
			if serveErr := adminapi.Serve(ctx, apiCfg, apiServer.Handler(), logger); serveErr != nil {
				logger.Errorf("REST API: %v", serveErr)
			}
		})
	}
	logger.Infof("Client ID authorization enabled via %s (usage: %s)", cfg.ClientsFile, usageFile)
	return mgr, func() { stopRun(); wg.Wait() }, nil
}

func runClientsCommand(args []string) int {
	env := clientscli.Env{ClientsFile: "clients.json", UsageFile: os.Getenv("USAGE_FILE")}
	if path := os.Getenv("CLIENTS_FILE"); path != "" {
		env.ClientsFile = path
	}
	return clientscli.Run(args, env, os.Stdout, os.Stderr)
}

func listen(cfg *config.Server, addr *net.UDPAddr, logger logx.Logger) (net.Listener, error) {
	certificate, err := dtlsdial.GenerateSelfSignedCert()
	if err != nil {
		return nil, fmt.Errorf("self-signed cert: %w", err)
	}
	dtlsOpts := []dtls.ServerOption{
		dtls.WithCertificates(certificate),
		dtls.WithExtendedMasterSecret(dtls.RequireExtendedMasterSecret),
		dtls.WithCipherSuites(dtls.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256),
		dtls.WithConnectionIDGenerator(dtls.RandomCIDGenerator(8)),
	}
	var listener net.Listener
	if cfg.Obf.Enabled() {
		logger.Infof("OBF profile=%s: listener only accepts clients with matching -obf-profile and -obf-key", cfg.Obf.Profile)
		obfListener, oerr := wire.Listen(string(cfg.Obf.Profile), addr, cfg.Obf.Key, cfg.Obf.Timing)
		if oerr != nil {
			return nil, fmt.Errorf("obf listen: %w", oerr)
		}
		listener, err = dtls.NewListenerWithOptions(obfListener, dtlsOpts...)
		if err != nil {
			_ = obfListener.Close()
		}
	} else {
		listener, err = dtls.ListenWithOptions("udp", addr, dtlsOpts...)
	}
	if err != nil {
		return nil, fmt.Errorf("dtls listen: %w", err)
	}
	return listener, nil
}

func serve(ctx context.Context, logger logx.Logger, listener net.Listener, gate *access.Manager, cfg *config.Server) {
	bonds := &bond.Server{}
	var wg sync.WaitGroup
	var backoff time.Duration
	for {
		select {
		case <-ctx.Done():
			wg.Wait()
			return
		default:
		}
		conn, err := listener.Accept()
		if err != nil {
			if ctx.Err() != nil {
				wg.Wait()
				return
			}
			// Отказ обычно устойчив (EMFILE): без паузы цикл сжёг бы ядро на ретраях.
			backoff = nextAcceptBackoff(backoff)
			logger.Warnf("accept: %v, retry in %s", err, backoff)
			select {
			case <-ctx.Done():
				wg.Wait()
				return
			case <-time.After(backoff):
			}
			continue
		}
		backoff = 0
		wg.Go(func() {
			_ = safego.Run(logger, func() { handleAccepted(ctx, logger, gate, conn, cfg, bonds) })
		})
	}
}

const (
	minAcceptBackoff = 5 * time.Millisecond
	maxAcceptBackoff = time.Second
)

func nextAcceptBackoff(d time.Duration) time.Duration {
	if d <= 0 {
		return minAcceptBackoff
	}
	if d *= 2; d > maxAcceptBackoff {
		return maxAcceptBackoff
	}
	return d
}

func wireMode(m config.ProxyMode) byte {
	if m == config.ProxyModeTCP {
		return clientsdb.ModeTCP
	}
	return clientsdb.ModeUDP
}

func modeName(b byte) string {
	switch b {
	case clientsdb.ModeTCPBond:
		return "tcp-bond"
	case clientsdb.ModeTCP:
		return string(config.ProxyModeTCP)
	case clientsdb.ModeUDP:
		return string(config.ProxyModeUDP)
	default:
		return fmt.Sprintf("unknown(%d)", b)
	}
}

func handleAccepted(ctx context.Context, logger logx.Logger, gate *access.Manager, conn net.Conn, cfg *config.Server, bonds *bond.Server) {
	defer func() {
		if closeErr := conn.Close(); closeErr != nil {
			logger.Warnf("failed to close incoming connection: %s", closeErr)
		}
	}()
	logger.Debugf("Connection from %s", conn.RemoteAddr())

	ctx1, cancel1 := context.WithTimeout(ctx, 30*time.Second)
	defer cancel1()

	dtlsConn, ok := conn.(*dtls.Conn)
	if !ok {
		logger.Errorf("Type error: expected *dtls.Conn")
		return
	}
	logger.Debugf("Start handshake")
	if err := dtlsConn.HandshakeContext(ctx1); err != nil {
		// Адрес обязателен: пачка таймаутов с новых адресов - признак того, что клиент
		// сменил relayed-адрес, а его сессия сюда не смигрировала.
		logger.Warnf("Handshake failed from %s: %v", conn.RemoteAddr(), err)
		return
	}
	logger.Debugf("Handshake done")

	var sess *access.Session
	hello, data, err := clientsdb.AcceptClientID(dtlsConn, func(h clientsdb.Hello) (*clientsdb.Profile, error) {
		if h.Mode == clientsdb.ModeQuery {
			if gate == nil {
				return nil, nil
			}
			return gate.Query(h)
		}
		s, admitErr := admitClient(cfg, gate, h)
		if admitErr != nil {
			return nil, admitErr
		}
		sess = s
		if s == nil {
			return nil, nil
		}
		return s.Profile(), nil
	})
	if sess != nil {
		defer sess.Close()
	}
	if err != nil {
		logger.Warnf("Client ID from %s rejected: %v", conn.RemoteAddr(), err)
		return
	}

	if hello.Mode == clientsdb.ModeQuery {
		logger.Debugf("Access query answered: client=%s from=%s", hello.ID, conn.RemoteAddr())
		return
	}

	clientID, clientMode := hello.ID, hello.Mode
	if sess != nil {
		ctx = sess.Context(ctx)
		data = sess.Conn(data)
	}

	logger.Infof("Session up: client=%s from=%s", clientID, conn.RemoteAddr())
	switch {
	case clientMode == clientsdb.ModeTCPBond:
		tcpserver.HandleBond(ctx, logger, data, cfg.Proxy.Connect, cfg.KCP.Profile, bonds, clientID)
	case cfg.Proxy.Mode == config.ProxyModeTCP:
		tcpserver.Handle(ctx, logger, data, cfg.Proxy.Connect, cfg.KCP.Profile)
	default:
		udpserver.Handle(ctx, logger, data, cfg.Proxy.Connect)
	}
	var denial *clientsdb.Denial
	if errors.As(context.Cause(ctx), &denial) {
		logger.Infof("Session revoked: client=%s from=%s reason=%s", clientID, conn.RemoteAddr(), denial.Reason)
	}
	logger.Infof("Session down: client=%s from=%s", clientID, conn.RemoteAddr())
}

// admitClient: режим клиента обязан совпасть с сервером, ID - быть допущен политикой доступа
// (если авторизация включена). Для открытого сервера возвращает nil-сессию.
func admitClient(cfg *config.Server, gate *access.Manager, h clientsdb.Hello) (*access.Session, error) {
	norm := h.Mode
	if norm == clientsdb.ModeTCPBond {
		norm = clientsdb.ModeTCP
	}
	if want := wireMode(cfg.Proxy.Mode); norm != clientsdb.ModeUnset && norm != want {
		return nil, fmt.Errorf("mode mismatch: клиент %s, сервер %s - приведите -mode к одному значению",
			modeName(h.Mode), cfg.Proxy.Mode)
	}
	if h.Mode == clientsdb.ModeUnset && cfg.Proxy.Mode == config.ProxyModeTCP {
		return nil, errors.New("mode mismatch: клиент без тега режима (udp), сервер tcp")
	}
	if gate == nil {
		return nil, nil
	}
	return gate.Admit(h)
}
