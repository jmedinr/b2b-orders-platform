package httpapi

import (
	"bytes"
	"errors"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// Every code the service can emit must have a status and title: a missing entry would produce status 0 and
// make WriteHeader panic.
func TestEveryCodeHasAKind(t *testing.T) {
	codes := []Code{
		CodeInvalidParameter, CodeProductNotFound, CodeProductNotAvailableInMarket,
		CodeRateLimited, CodeInternalError, CodeServiceUnavailable, CodeRequestRejected,
	}
	for _, code := range codes {
		kind, ok := problemKinds[code]
		if !ok || kind.status == 0 || kind.title == "" {
			t.Errorf("code %s has no complete problem kind: %+v", code, kind)
		}
	}
}

func TestFromHumaError(t *testing.T) {
	cause := errors.New("db password=secret")
	tests := []struct {
		name       string
		status     int
		wantStatus int
		wantCode   Code
	}{
		{"validation default 422 becomes the contract's 400", http.StatusUnprocessableEntity, http.StatusBadRequest, CodeInvalidParameter},
		{"explicit 400", http.StatusBadRequest, http.StatusBadRequest, CodeInvalidParameter},
		{"429", http.StatusTooManyRequests, http.StatusTooManyRequests, CodeRateLimited},
		{"503", http.StatusServiceUnavailable, http.StatusServiceUnavailable, CodeServiceUnavailable},
		{"other 5xx", http.StatusBadGateway, http.StatusInternalServerError, CodeInternalError},
		{"other 4xx keeps its status, never a fake 400 or business 404", http.StatusNotFound, http.StatusNotFound, CodeRequestRejected},
		{"406", http.StatusNotAcceptable, http.StatusNotAcceptable, CodeRequestRejected},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			p, ok := fromHumaError(tt.status, "msg", cause).(*Problem)
			if !ok {
				t.Fatal("fromHumaError must return *Problem")
			}
			if p.Status != tt.wantStatus || p.Code != tt.wantCode || p.Title == "" {
				t.Fatalf("got %d %s %q, want %d %s", p.Status, p.Code, p.Title, tt.wantStatus, tt.wantCode)
			}
			if tt.wantStatus >= http.StatusInternalServerError && strings.Contains(p.Detail, "secret") {
				t.Fatalf("server error leaked its cause: %q", p.Detail)
			}
		})
	}
}

func TestValidationDetailsAreGenericAndNeverQuoteInput(t *testing.T) {
	targets := []string{
		"/products/PRD-001?market=ZZ-secret-value",
		"/products/PRD-001",
		"/products/PRD.<script>?market=MX",
	}
	for _, target := range targets {
		detail, _ := decode(t, get(t, seededRouter(), target))["detail"].(string)
		for _, leak := range []string{"expected", "one of", "pattern", "^[", "secret", "script", "MX,CO,PE"} {
			if strings.Contains(detail, leak) {
				t.Errorf("%s: detail %q leaks %q", target, detail, leak)
			}
		}
		if !strings.HasSuffix(detail, " is invalid") {
			t.Errorf("%s: detail %q is not the generic per-field message", target, detail)
		}
	}
}

func TestInstanceIsNeverDecodedClientInput(t *testing.T) {
	rec := get(t, seededRouter(), "/products/%3Cscript%3E%0Aevil?market=MX")
	body := decode(t, rec)
	if instance, _ := body["instance"].(string); strings.ContainsAny(instance, "<>\n") {
		t.Fatalf("instance echoes decoded input: %q", instance)
	}
}

func TestSecurityHeadersOnEveryResponse(t *testing.T) {
	targets := []string{HealthPath, productPath, "/products/PRD-999?market=MX", "/products/PRD-001?market=US", "/nope", OpenAPIPath + ".json"}
	want := map[string]string{
		"X-Content-Type-Options":  "nosniff",
		"Cache-Control":           "no-store",
		"Content-Security-Policy": "default-src 'none'; frame-ancestors 'none'",
		"Referrer-Policy":         "no-referrer",
	}
	for _, target := range targets {
		rec := get(t, seededRouter(), target)
		for name, value := range want {
			if got := rec.Header().Get(name); got != value {
				t.Errorf("%s: %s = %q, want %q", target, name, got, value)
			}
		}
	}
}

func TestTraceabilityHeadersNeverCauseAnError(t *testing.T) {
	req := httptest.NewRequest(http.MethodGet, productPath, nil)
	req.Header.Set(headerCorrelationID, strings.Repeat("c", 200))
	req.Header.Set(headerOrderID, strings.Repeat("o", 80))
	rec := serve(t, seededRouter(), req)

	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want 200: log-only headers must not reject the request", rec.Code)
	}
	if got := rec.Header().Get(headerCorrelationID); got == "" || len(got) > 128 {
		t.Fatalf("an oversized correlation id must be replaced, got %q", got)
	}
}

func TestSuccessEchoesTheCorrelationID(t *testing.T) {
	req := httptest.NewRequest(http.MethodGet, productPath, nil)
	req.Header.Set(headerCorrelationID, "evt-01J8ZP6M5E4RH0K7Y2N9A3TQWX")
	rec := serve(t, seededRouter(), req)
	if rec.Code != http.StatusOK || rec.Header().Get(headerCorrelationID) != "evt-01J8ZP6M5E4RH0K7Y2N9A3TQWX" {
		t.Fatalf("got %d with correlation %q", rec.Code, rec.Header().Get(headerCorrelationID))
	}
}

func TestAccessLogDoesNotInventAStatus(t *testing.T) {
	var logs bytes.Buffer
	silent := http.HandlerFunc(func(http.ResponseWriter, *http.Request) {}) // e.g. the client gave up
	withAccessLog(slog.New(slog.NewJSONHandler(&logs, nil)), silent).
		ServeHTTP(httptest.NewRecorder(), httptest.NewRequest(http.MethodGet, productPath, nil))

	if !strings.Contains(logs.String(), `"status":0`) {
		t.Fatalf("a request without a response must be logged with status 0: %s", logs.String())
	}
}
