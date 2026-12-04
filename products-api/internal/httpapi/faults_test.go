package httpapi

import (
	"context"
	"encoding/json"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/product"
	"github.com/jmedinr/b2b-orders-platform/products-api/internal/storage/memory"
)

func faultRouter() http.Handler {
	return NewRouter(slog.New(slog.DiscardHandler), product.NewService(memory.NewSeeded()), WithFaultInjection())
}

func TestFaultsAreOffByDefault(t *testing.T) {
	for _, id := range []string{FaultUnavailable, FaultSlow, FaultRawNotFound, FaultUnknownEnum} {
		assertProblem(t, get(t, seededRouter(), "/products/"+id+"?market=MX"), http.StatusNotFound, CodeProductNotFound)
	}
}

func TestFaultUnavailable(t *testing.T) {
	rec := get(t, faultRouter(), "/products/"+FaultUnavailable+"?market=MX")
	assertProblem(t, rec, http.StatusServiceUnavailable, CodeServiceUnavailable)
	if rec.Header().Get(headerRetryAfter) != retryAfterSecond {
		t.Fatalf("Retry-After = %q, want %q", rec.Header().Get(headerRetryAfter), retryAfterSecond)
	}
}

func TestFaultRawNotFoundHasNoContractCode(t *testing.T) {
	rec := get(t, faultRouter(), "/products/"+FaultRawNotFound+"?market=MX")
	if rec.Code != http.StatusNotFound || strings.Contains(rec.Body.String(), "code") ||
		rec.Header().Get("Content-Type") == problemContentType {
		t.Fatalf("want a plain 404 without a business code, got %d %q", rec.Code, rec.Body.String())
	}
}

func TestFaultUnknownEnum(t *testing.T) {
	rec := get(t, faultRouter(), "/products/"+FaultUnknownEnum+"?market=MX")
	var body map[string]string
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil || rec.Code != http.StatusOK {
		t.Fatalf("want 200 JSON, got %d %q (%v)", rec.Code, rec.Body.String(), err)
	}
	if product.TaxCategory(body["taxCategory"]) == product.TaxStandard || body["taxCategory"] == "" {
		t.Fatalf("taxCategory = %q, want a value outside the contract", body["taxCategory"])
	}
}

func TestFaultSlowAnswersAfterTheDelay(t *testing.T) {
	const delay = 50 * time.Millisecond
	handler := withFaults(slog.New(slog.DiscardHandler), delay, http.NotFoundHandler())

	start := time.Now()
	rec := get(t, handler, "/products/"+FaultSlow+"?market=MX")

	if elapsed := time.Since(start); elapsed < delay {
		t.Fatalf("answered after %s, want at least %s", elapsed, delay)
	}
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), FaultSlow) {
		t.Fatalf("want 200 with the slow product, got %d %q", rec.Code, rec.Body.String())
	}
}

func TestFaultSlowStopsWhenTheClientGivesUp(t *testing.T) {
	handler := withFaults(slog.New(slog.DiscardHandler), time.Hour, http.NotFoundHandler())
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Millisecond)
	defer cancel()
	req := httptest.NewRequestWithContext(ctx, http.MethodGet, "/products/"+FaultSlow+"?market=MX", nil)

	done := make(chan struct{})
	go func() { serve(t, handler, req); close(done) }()
	select {
	case <-done:
	case <-time.After(5 * time.Second):
		t.Fatal("the slow fault kept the handler busy after the client gave up")
	}
}

func TestFaultsLeaveRealProductsAlone(t *testing.T) {
	rec := get(t, faultRouter(), productPath)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"productId":"PRD-001"`) {
		t.Fatalf("real product affected by fault injection: %d %s", rec.Code, rec.Body.String())
	}
}

func TestFaultsOnlyAnswerGET(t *testing.T) {
	rec := serve(t, faultRouter(), httptest.NewRequest(http.MethodPost, "/products/"+FaultUnavailable, nil))
	if rec.Code == http.StatusServiceUnavailable {
		t.Fatalf("a POST must not trigger the fault, got %d", rec.Code)
	}
}
