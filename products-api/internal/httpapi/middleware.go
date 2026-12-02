package httpapi

import (
	"context"
	"crypto/rand"
	"log/slog"
	"net/http"
	"regexp"
	"time"
)

const (
	headerCorrelationID = "X-Correlation-Id"
	headerOrderID       = "X-Order-Id"
	headerRetryAfter    = "Retry-After"
)

// Accepted correlation and order ids: a safe charset and the lengths of the contract. Anything else is not
// trusted (it would end up in logs): the correlation id is replaced by a generated one and the order id dropped.
// These headers never cause an error response: the operation documents them but does not validate them.
var (
	correlationIDPattern = regexp.MustCompile(`^[A-Za-z0-9._:-]{1,128}$`)
	orderIDPattern       = regexp.MustCompile(`^[A-Za-z0-9._:-]{1,64}$`)
)

type contextKey int

const correlationIDKey contextKey = iota

// CorrelationID returns the correlation id of the request (empty outside a request).
func CorrelationID(ctx context.Context) string {
	id, _ := ctx.Value(correlationIDKey).(string)
	return id
}

// withCorrelation reads X-Correlation-Id (or generates one), stores it in the request context and echoes it
// back on every response, errors included.
func withCorrelation(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		id := r.Header.Get(headerCorrelationID)
		if !correlationIDPattern.MatchString(id) {
			id = rand.Text()
		}
		w.Header().Set(headerCorrelationID, id)
		next.ServeHTTP(w, r.WithContext(context.WithValue(r.Context(), correlationIDKey, id)))
	})
}

// withSecurityHeaders sets the defensive headers on every response (RS-08). The API serves JSON only, so the
// content policy denies everything; no HSTS because the service speaks plain HTTP inside the platform network.
func withSecurityHeaders(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := w.Header()
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("Cache-Control", "no-store")
		h.Set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
		h.Set("Referrer-Policy", "no-referrer")
		next.ServeHTTP(w, r)
	})
}

// statusRecorder captures the status code for the access log. statusNotSent marks a request that ended without
// a response (e.g. the client gave up), so the log never reports a status that was not sent.
type statusRecorder struct {
	http.ResponseWriter
	status int
}

const statusNotSent = 0

func (s *statusRecorder) WriteHeader(code int) {
	if s.status == statusNotSent {
		s.status = code
	}
	s.ResponseWriter.WriteHeader(code)
}

func (s *statusRecorder) Write(b []byte) (int, error) {
	if s.status == statusNotSent {
		s.status = http.StatusOK // implicit 200, as net/http does
	}
	return s.ResponseWriter.Write(b)
}

// Unwrap lets http.ResponseController reach the underlying writer.
func (s *statusRecorder) Unwrap() http.ResponseWriter { return s.ResponseWriter }

// withAccessLog writes one structured line per request. It never logs bodies or query values.
func withAccessLog(logger *slog.Logger, next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		rec := &statusRecorder{ResponseWriter: w}
		next.ServeHTTP(rec, r)

		attrs := []slog.Attr{
			slog.String("event", "http_request"),
			slog.String("method", r.Method),
			slog.String("path", r.URL.Path),
			slog.Int("status", rec.status),
			slog.Int64("durationMs", time.Since(start).Milliseconds()),
			slog.String("correlationId", CorrelationID(r.Context())),
		}
		if orderID := r.Header.Get(headerOrderID); orderIDPattern.MatchString(orderID) {
			attrs = append(attrs, slog.String("orderId", orderID))
		}
		logger.LogAttrs(r.Context(), slog.LevelInfo, "request completed", attrs...)
	})
}

// withRecover turns a panic into a 500 problem instead of a dropped connection, and logs it.
func withRecover(logger *slog.Logger, next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		defer func() {
			if v := recover(); v != nil {
				if v == http.ErrAbortHandler { // net/http's own signal to abort the response: let it through
					panic(v)
				}
				logger.ErrorContext(r.Context(), "panic while serving request",
					slog.Any("panic", v), slog.String("correlationId", CorrelationID(r.Context())))
				writeProblem(w, r, newProblem(CodeInternalError, detailInternal))
			}
		}()
		next.ServeHTTP(w, r)
	})
}
