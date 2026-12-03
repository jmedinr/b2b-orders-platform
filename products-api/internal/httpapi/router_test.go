package httpapi

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/product"
	"github.com/jmedinr/b2b-orders-platform/products-api/internal/storage/memory"
)

const productPath = "/products/PRD-001?market=MX"

// stubGetter returns a fixed error, or panics, to exercise the paths the seed cannot reach.
type stubGetter struct {
	err      error
	panicked bool
}

func (s stubGetter) Get(context.Context, string, product.Market) (product.Product, error) {
	if s.panicked {
		panic("boom")
	}
	return product.Product{}, s.err
}

func seededRouter() http.Handler {
	return NewRouter(slog.New(slog.DiscardHandler), product.NewService(memory.NewSeeded()))
}

func serve(t *testing.T, h http.Handler, req *http.Request) *httptest.ResponseRecorder {
	t.Helper()
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func get(t *testing.T, h http.Handler, target string) *httptest.ResponseRecorder {
	t.Helper()
	return serve(t, h, httptest.NewRequest(http.MethodGet, target, nil))
}

func decode(t *testing.T, rec *httptest.ResponseRecorder) map[string]any {
	t.Helper()
	var body map[string]any
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatalf("invalid JSON body %q: %v", rec.Body.String(), err)
	}
	return body
}

// assertProblem checks the shared error standard: status, content type, code and the request-bound fields.
func assertProblem(t *testing.T, rec *httptest.ResponseRecorder, status int, code Code) map[string]any {
	t.Helper()
	if rec.Code != status {
		t.Fatalf("status = %d, want %d (body %s)", rec.Code, status, rec.Body.String())
	}
	if ct := rec.Header().Get("Content-Type"); ct != problemContentType {
		t.Fatalf("Content-Type = %q, want %q", ct, problemContentType)
	}
	body := decode(t, rec)
	if body["code"] != string(code) || body["status"] != float64(status) {
		t.Fatalf("code/status = %v/%v, want %s/%d", body["code"], body["status"], code, status)
	}
	if !strings.HasPrefix(body["type"].(string), problemTypePrefix) || body["title"] == "" {
		t.Fatalf("type/title not set: %v", body)
	}
	if body["correlationId"] == "" || body["correlationId"] != rec.Header().Get(headerCorrelationID) {
		t.Fatalf("correlationId %v must match the response header %q", body["correlationId"], rec.Header().Get(headerCorrelationID))
	}
	if _, err := time.Parse(time.RFC3339, body["timestamp"].(string)); err != nil {
		t.Fatalf("timestamp is not RFC 3339: %v", body["timestamp"])
	}
	if _, ok := body["$schema"]; ok {
		t.Fatal("problem must not carry $schema")
	}
	return body
}

func TestHealthReturnsUp(t *testing.T) {
	rec := get(t, seededRouter(), HealthPath)

	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want %d", rec.Code, http.StatusOK)
	}
	if ct := rec.Header().Get("Content-Type"); ct != "application/json" {
		t.Fatalf("Content-Type = %q, want application/json", ct)
	}
	if got := strings.TrimSpace(rec.Body.String()); got != `{"status":"UP"}` {
		t.Fatalf("body = %s, want {\"status\":\"UP\"}", got)
	}
}

func TestHealthRejectsOtherMethods(t *testing.T) {
	rec := serve(t, seededRouter(), httptest.NewRequest(http.MethodPost, HealthPath, nil))
	if rec.Code != http.StatusMethodNotAllowed {
		t.Fatalf("status = %d, want %d", rec.Code, http.StatusMethodNotAllowed)
	}
}

func TestGetProduct(t *testing.T) {
	rec := get(t, seededRouter(), productPath)

	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want 200 (body %s)", rec.Code, rec.Body.String())
	}
	if ct := rec.Header().Get("Content-Type"); ct != "application/json" {
		t.Fatalf("Content-Type = %q, want application/json", ct)
	}
	if rec.Header().Get("Link") != "" {
		t.Fatal("unexpected Link header (Huma schema links must be disabled)")
	}
	want := `{"productId":"PRD-001","name":"Bebida 600 ml","sku":"BEB-600-PET","status":"ACTIVE","taxCategory":"STANDARD"}`
	if got := strings.TrimSpace(rec.Body.String()); got != want {
		t.Fatalf("body = %s\nwant   %s", got, want)
	}
}

func TestGetProductTaxCategoryDependsOnMarket(t *testing.T) {
	body := decode(t, get(t, seededRouter(), "/products/PRD-004?market=CO"))
	if body["taxCategory"] != "REDUCED" {
		t.Fatalf("taxCategory = %v, want REDUCED", body["taxCategory"])
	}
}

func TestBusinessNotFound(t *testing.T) {
	tests := []struct {
		name   string
		target string
		code   Code
	}{
		{"unknown product", "/products/PRD-999?market=MX", CodeProductNotFound},
		{"ids are case-sensitive", "/products/prd-001?market=MX", CodeProductNotFound},
		{"not sold in the market", "/products/PRD-011?market=MX", CodeProductNotAvailableInMarket},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			rec := get(t, seededRouter(), tt.target)
			body := assertProblem(t, rec, http.StatusNotFound, tt.code)
			if body["instance"] != strings.Split(tt.target, "?")[0] {
				t.Fatalf("instance = %v, want the request path", body["instance"])
			}
		})
	}
}

func TestInvalidParametersAre400(t *testing.T) {
	tests := []struct {
		name     string
		target   string
		rejected string // the client value that must not be echoed in detail ("" when there is none)
	}{
		{"missing market", "/products/PRD-001", ""},
		{"unsupported market", "/products/PRD-001?market=US", "US"},
		{"market is case-sensitive", "/products/PRD-001?market=mx", "mx"},
		{"id with forbidden characters", "/products/PRD.001?market=MX", "PRD.001"},
		{"id too long", "/products/" + strings.Repeat("A", 65) + "?market=MX", strings.Repeat("A", 65)},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			body := assertProblem(t, get(t, seededRouter(), tt.target), http.StatusBadRequest, CodeInvalidParameter)
			if tt.rejected != "" && strings.Contains(body["detail"].(string), tt.rejected) {
				t.Fatalf("detail must not echo the rejected value %q: %v", tt.rejected, body["detail"])
			}
		})
	}
}

func TestWrongRouteIsNotABusinessAnswer(t *testing.T) {
	rec := get(t, seededRouter(), "/product/PRD-001?market=MX")
	body := assertProblem(t, rec, http.StatusNotFound, CodeRequestRejected)
	if strings.Contains(rec.Body.String(), "PRODUCT_NOT_FOUND") || body["instance"] != "/product/PRD-001" {
		t.Fatalf("a wrong route must be a generic rejection, not a business answer: %s", rec.Body.String())
	}
}

func TestUnknownRouteDoesNotEchoDecodedPath(t *testing.T) {
	rec := get(t, seededRouter(), "/nope%3Cscript%3E")
	assertProblem(t, rec, http.StatusNotFound, CodeRequestRejected)
	if strings.Contains(rec.Body.String(), "<script>") {
		t.Fatalf("decoded path echoed: %s", rec.Body.String())
	}
}

func TestWrongMethodKeepsStatus405AsProblem(t *testing.T) {
	rec := serve(t, seededRouter(), httptest.NewRequest(http.MethodDelete, "/products/PRD-001?market=MX", nil))
	assertProblem(t, rec, http.StatusMethodNotAllowed, CodeRequestRejected)
	if rec.Header().Get("Allow") == "" {
		t.Fatal("405 must keep the Allow header")
	}
}

func TestUnexpectedErrorsDoNotLeak(t *testing.T) {
	var logs bytes.Buffer
	logger := slog.New(slog.NewJSONHandler(&logs, nil))
	router := NewRouter(logger, stubGetter{err: errors.New("mongo://user:secret@db refused")})

	body := assertProblem(t, get(t, router, productPath), http.StatusInternalServerError, CodeInternalError)

	if strings.Contains(body["detail"].(string), "secret") {
		t.Fatalf("internal error leaked to the client: %v", body["detail"])
	}
	if !strings.Contains(logs.String(), "product lookup failed") {
		t.Fatal("the real cause must be logged")
	}
}

func TestCancelledRequestIs503(t *testing.T) {
	router := NewRouter(slog.New(slog.DiscardHandler), stubGetter{err: context.Canceled})
	assertProblem(t, get(t, router, productPath), http.StatusServiceUnavailable, CodeServiceUnavailable)
}

func TestPanicIsA500Problem(t *testing.T) {
	router := NewRouter(slog.New(slog.DiscardHandler), stubGetter{panicked: true})
	assertProblem(t, get(t, router, productPath), http.StatusInternalServerError, CodeInternalError)
}

func TestCorrelationID(t *testing.T) {
	t.Run("echoed when valid", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/products/PRD-999?market=MX", nil)
		req.Header.Set(headerCorrelationID, "01J8ZP6M5E4RH0K7Y2N9A3TQWX")
		rec := serve(t, seededRouter(), req)
		body := assertProblem(t, rec, http.StatusNotFound, CodeProductNotFound)
		if body["correlationId"] != "01J8ZP6M5E4RH0K7Y2N9A3TQWX" {
			t.Fatalf("correlationId = %v, want the incoming one", body["correlationId"])
		}
	})
	t.Run("generated when absent", func(t *testing.T) {
		rec := get(t, seededRouter(), productPath)
		if rec.Header().Get(headerCorrelationID) == "" {
			t.Fatal("a correlation id must be generated")
		}
	})
	t.Run("replaced when unsafe for logs", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, productPath, nil)
		req.Header.Set(headerCorrelationID, "abc\" injected=1")
		rec := serve(t, seededRouter(), req)
		if got := rec.Header().Get(headerCorrelationID); got == "" || strings.Contains(got, "injected") {
			t.Fatalf("unsafe correlation id was kept: %q", got)
		}
	})
}

func TestAccessLogHasNoQueryValuesAndDropsUnsafeOrderIDs(t *testing.T) {
	var logs bytes.Buffer
	router := NewRouter(slog.New(slog.NewJSONHandler(&logs, nil)), product.NewService(memory.NewSeeded()))
	req := httptest.NewRequest(http.MethodGet, productPath, nil)
	req.Header.Set(headerOrderID, "ORD\nforged")
	serve(t, router, req)

	line := logs.String()
	if !strings.Contains(line, `"path":"/products/PRD-001"`) || strings.Contains(line, "market=MX") {
		t.Fatalf("access log must carry the path without the query: %s", line)
	}
	if strings.Contains(line, "forged") {
		t.Fatalf("unsafe order id reached the log: %s", line)
	}
}

func TestOpenAPIIsServed(t *testing.T) {
	rec := get(t, seededRouter(), OpenAPIPath+".json")
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want 200", rec.Code)
	}
	if !strings.Contains(rec.Body.String(), `"operationId":"getProduct"`) {
		t.Fatal("specification does not describe getProduct")
	}
	if docs := get(t, seededRouter(), "/docs"); docs.Code != http.StatusNotFound || docs.Header().Get("Content-Type") != problemContentType {
		t.Fatalf("documentation UI must be disabled, got %d", docs.Code)
	}
}

func TestRateLimitAnswers429WithRetryAfterUnderBurstAndSparesHealth(t *testing.T) {
	router := NewRouter(slog.New(slog.DiscardHandler), product.NewService(memory.NewSeeded()), WithRateLimit(3))
	for range 3 {
		if rec := get(t, router, productPath); rec.Code != http.StatusOK {
			t.Fatalf("within the burst: status %d", rec.Code)
		}
	}
	rec := get(t, router, productPath)
	body := assertProblem(t, rec, http.StatusTooManyRequests, CodeRateLimited)
	if rec.Header().Get(headerRetryAfter) != "1" {
		t.Fatalf("Retry-After = %q", rec.Header().Get(headerRetryAfter))
	}
	if body["detail"] != detailRateLimited {
		t.Fatalf("detail = %v", body["detail"])
	}
	if rec := get(t, router, HealthPath); rec.Code != http.StatusOK {
		t.Fatalf("health must not be rate limited, got %d", rec.Code)
	}
}

func TestTokenBucketRefillsOverTime(t *testing.T) {
	now := time.Unix(0, 0)
	bucket := newTokenBucket(2, func() time.Time { return now })
	if !bucket.allow() || !bucket.allow() || bucket.allow() {
		t.Fatal("burst of 2 expected")
	}
	now = now.Add(500 * time.Millisecond)
	if !bucket.allow() || bucket.allow() {
		t.Fatal("one token should have refilled after 500 ms")
	}
}

func TestResponsesCarryNoServerBanner(t *testing.T) {
	for _, target := range []string{productPath, "/nope", "/products/PRD-001"} {
		h := get(t, seededRouter(), target).Header()
		for _, banner := range []string{"Server", "X-Powered-By"} {
			if h.Get(banner) != "" {
				t.Errorf("%s: unexpected %s header %q", target, banner, h.Get(banner))
			}
		}
	}
}

func TestInvalidMarketFromTheDomainIs400(t *testing.T) {
	router := NewRouter(slog.New(slog.DiscardHandler), stubGetter{err: product.ErrInvalidMarket})
	body := assertProblem(t, get(t, router, productPath), http.StatusBadRequest, CodeInvalidParameter)
	if body["detail"] != "Unsupported market" {
		t.Fatalf("detail = %v", body["detail"])
	}
}

func TestAbortHandlerPanicIsNotTurnedIntoAProblem(t *testing.T) {
	handler := withRecover(slog.New(slog.DiscardHandler), http.HandlerFunc(func(http.ResponseWriter, *http.Request) {
		panic(http.ErrAbortHandler)
	}))
	defer func() {
		if recover() != http.ErrAbortHandler {
			t.Fatal("http.ErrAbortHandler must propagate")
		}
	}()
	handler.ServeHTTP(httptest.NewRecorder(), httptest.NewRequest(http.MethodGet, productPath, nil))
}
