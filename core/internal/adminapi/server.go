// Package adminapi - REST API управления клиентами сервера с авторизацией по токену.
package adminapi

import (
	"context"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"strings"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/access"
	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
	"github.com/samosvalishe/free-turn-proxy/internal/logx"
)

const (
	// MinTokenLen - минимальная длина токена: короткие токены подбираются.
	MinTokenLen = 32
	maxBodyLen  = 1 << 20
)

// LoadToken читает токен из файла (пробелы по краям отбрасываются) и проверяет его длину.
func LoadToken(path string) (string, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return "", fmt.Errorf("read api token: %w", err)
	}
	token := strings.TrimSpace(string(b))
	if len(token) < MinTokenLen {
		return "", fmt.Errorf("api token must be at least %d characters", MinTokenLen)
	}
	return token, nil
}

// Server - обработчики REST API.
type Server struct {
	admin  *access.Admin
	digest [sha256.Size]byte
	log    logx.Logger
}

func New(admin *access.Admin, token string, log logx.Logger) (*Server, error) {
	if len(token) < MinTokenLen {
		return nil, fmt.Errorf("api token must be at least %d characters", MinTokenLen)
	}
	return &Server{admin: admin, digest: sha256.Sum256([]byte(token)), log: log}, nil
}

// Handler возвращает маршрутизатор API.
func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /v1/healthz", func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
	})
	mux.Handle("GET /v1/stats", s.auth(s.handle(s.stats)))
	mux.Handle("GET /v1/clients", s.auth(s.handle(s.list)))
	mux.Handle("POST /v1/clients", s.auth(s.handle(s.create)))
	mux.Handle("GET /v1/clients/{id}", s.auth(s.handle(s.get)))
	mux.Handle("PATCH /v1/clients/{id}", s.auth(s.handle(s.update)))
	// POST - синоним PATCH для клиентов, у которых нет PATCH (HttpURLConnection).
	mux.Handle("POST /v1/clients/{id}", s.auth(s.handle(s.update)))
	mux.Handle("DELETE /v1/clients/{id}", s.auth(s.handle(s.remove)))
	mux.Handle("POST /v1/clients/{id}/reset-usage", s.auth(s.handle(s.resetUsage)))
	mux.Handle("POST /v1/clients/{id}/reset-devices", s.auth(s.handle(s.resetDevices)))
	return mux
}

func (s *Server) auth(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		const prefix = "Bearer "
		header := r.Header.Get("Authorization")
		if len(header) > len(prefix) && strings.EqualFold(header[:len(prefix)], prefix) {
			got := sha256.Sum256([]byte(strings.TrimSpace(header[len(prefix):])))
			if subtle.ConstantTimeCompare(got[:], s.digest[:]) == 1 {
				next.ServeHTTP(w, r)
				return
			}
		}
		w.Header().Set("WWW-Authenticate", `Bearer realm="freeturn"`)
		writeError(w, http.StatusUnauthorized, "unauthorized", "missing or invalid token")
	})
}

type handlerFunc func(w http.ResponseWriter, r *http.Request) error

func (s *Server) handle(h handlerFunc) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		err := h(w, r)
		if err == nil {
			return
		}
		var tooLarge *http.MaxBytesError
		switch {
		case errors.Is(err, clientsdb.ErrNotFound):
			writeError(w, http.StatusNotFound, "not_found", "client not found")
		case errors.Is(err, clientsdb.ErrExists):
			writeError(w, http.StatusConflict, "already_exists", "client already exists")
		case errors.Is(err, clientsdb.ErrInvalid):
			writeError(w, http.StatusBadRequest, "invalid_request", err.Error())
		case errors.As(err, &tooLarge):
			writeError(w, http.StatusRequestEntityTooLarge, "too_large", "request body too large")
		default:
			if s.log != nil {
				s.log.Errorf("api %s %s: %v", r.Method, r.URL.Path, err)
			}
			writeError(w, http.StatusInternalServerError, "internal", "internal error")
		}
	})
}

type createRequest struct {
	ID string `json:"id"`
	access.Patch
}

func (s *Server) stats(w http.ResponseWriter, _ *http.Request) error {
	writeJSON(w, http.StatusOK, s.admin.Stats())
	return nil
}

func (s *Server) list(w http.ResponseWriter, _ *http.Request) error {
	writeJSON(w, http.StatusOK, map[string]any{"clients": s.admin.List()})
	return nil
}

func (s *Server) get(w http.ResponseWriter, r *http.Request) error {
	view, err := s.admin.Get(r.PathValue("id"))
	if err != nil {
		return err
	}
	writeJSON(w, http.StatusOK, view)
	return nil
}

func (s *Server) create(w http.ResponseWriter, r *http.Request) error {
	var req createRequest
	if err := decodeBody(w, r, &req); err != nil {
		return err
	}
	view, err := s.admin.Create(req.ID, req.Patch)
	if err != nil {
		return err
	}
	writeJSON(w, http.StatusCreated, view)
	return nil
}

func (s *Server) update(w http.ResponseWriter, r *http.Request) error {
	var patch access.Patch
	if err := decodeBody(w, r, &patch); err != nil {
		return err
	}
	view, err := s.admin.Update(r.PathValue("id"), patch)
	if err != nil {
		return err
	}
	writeJSON(w, http.StatusOK, view)
	return nil
}

func (s *Server) remove(w http.ResponseWriter, r *http.Request) error {
	if err := s.admin.Delete(r.PathValue("id")); err != nil {
		return err
	}
	w.WriteHeader(http.StatusNoContent)
	return nil
}

func (s *Server) resetUsage(w http.ResponseWriter, r *http.Request) error {
	view, err := s.admin.ResetUsage(r.PathValue("id"))
	if err != nil {
		return err
	}
	writeJSON(w, http.StatusOK, view)
	return nil
}

func (s *Server) resetDevices(w http.ResponseWriter, r *http.Request) error {
	view, err := s.admin.ResetDevices(r.PathValue("id"))
	if err != nil {
		return err
	}
	writeJSON(w, http.StatusOK, view)
	return nil
}

func decodeBody(w http.ResponseWriter, r *http.Request, dst any) error {
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, maxBodyLen))
	dec.DisallowUnknownFields()
	if err := dec.Decode(dst); err != nil {
		var tooLarge *http.MaxBytesError
		if errors.As(err, &tooLarge) {
			return err
		}
		return fmt.Errorf("%w: malformed JSON body: %v", clientsdb.ErrInvalid, err)
	}
	if _, err := dec.Token(); !errors.Is(err, io.EOF) {
		return fmt.Errorf("%w: unexpected data after JSON body", clientsdb.ErrInvalid)
	}
	return nil
}

type errorBody struct {
	Error struct {
		Code    string `json:"code"`
		Message string `json:"message"`
	} `json:"error"`
}

func writeError(w http.ResponseWriter, status int, code, message string) {
	var body errorBody
	body.Error.Code, body.Error.Message = code, message
	writeJSON(w, status, body)
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

// ListenConfig - параметры HTTP-сервера API.
type ListenConfig struct {
	Addr     string
	CertFile string
	KeyFile  string
}

// CheckListenConfig отклоняет небезопасную конфигурацию: токен нельзя гонять по сети открытым текстом.
func CheckListenConfig(c ListenConfig) error {
	if (c.CertFile == "") != (c.KeyFile == "") {
		return errors.New("api-tls-cert and api-tls-key must be set together")
	}
	if c.CertFile != "" {
		return nil
	}
	host, _, err := net.SplitHostPort(c.Addr)
	if err != nil {
		return fmt.Errorf("api listen address: %w", err)
	}
	if ip := net.ParseIP(host); host == "localhost" || (ip != nil && ip.IsLoopback()) {
		return nil
	}
	return fmt.Errorf("api listens on %s without TLS: set api-tls-cert/api-tls-key or bind to 127.0.0.1", c.Addr)
}

// Serve запускает API и работает до отмены ctx, затем корректно останавливает сервер.
func Serve(ctx context.Context, c ListenConfig, h http.Handler, log logx.Logger) error {
	if err := CheckListenConfig(c); err != nil {
		return err
	}
	ln, err := net.Listen("tcp", c.Addr)
	if err != nil {
		return fmt.Errorf("api listen: %w", err)
	}
	srv := &http.Server{
		Handler:           h,
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       15 * time.Second,
		WriteTimeout:      15 * time.Second,
		IdleTimeout:       60 * time.Second,
		MaxHeaderBytes:    16 << 10,
	}
	errc := make(chan error, 1)
	go func() {
		if c.CertFile != "" {
			errc <- srv.ServeTLS(ln, c.CertFile, c.KeyFile)
		} else {
			errc <- srv.Serve(ln)
		}
	}()
	log.Infof("REST API listening on %s (tls=%t)", ln.Addr(), c.CertFile != "")
	select {
	case err = <-errc:
		return err
	case <-ctx.Done():
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		_ = srv.Shutdown(shutdownCtx)
		return nil
	}
}
