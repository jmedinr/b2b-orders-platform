package httpapi

import (
	"encoding/json"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/product"
)

// Fault injection (RF-27): special product ids that simulate the failures order-processor must classify, so
// transient and definitive failures can be shown end to end with Docker Compose, not only with WireMock.
// Enabled only with FAULT_INJECTION_ENABLED=true; off by default and in every test of the real catalogue.
const (
	FaultUnavailable = "PRD-FAIL-503"     // transient: 503 problem with Retry-After
	FaultSlow        = "PRD-SLOW"         // transient: answers after the consumer's 1.5 s read timeout
	FaultRawNotFound = "PRD-FAIL-404-RAW" // definitive: 404 without a contract code (not a business answer)
	FaultUnknownEnum = "PRD-FAIL-ENUM"    // definitive: 200 with a taxCategory outside the contract

	productsPrefix   = "/products/"
	slowFaultDelay   = 3 * time.Second // > 1.5 s read timeout of order-processor, < 10 s server write timeout
	retryAfterSecond = "1"

	unknownTaxCategory = "LUXURY" // deliberately outside the contract enum
)

// withFaults answers the fault ids before routing; every other request goes through untouched.
func withFaults(logger *slog.Logger, delay time.Duration, next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		id, isProduct := strings.CutPrefix(r.URL.Path, productsPrefix)
		if r.Method != http.MethodGet || !isProduct {
			next.ServeHTTP(w, r)
			return
		}
		fault := faultFor(id, delay)
		if fault == nil {
			next.ServeHTTP(w, r)
			return
		}
		logger.WarnContext(r.Context(), "fault injected",
			slog.String("event", "fault_injected"), slog.String("productId", id),
			slog.String("correlationId", CorrelationID(r.Context())))
		fault(w, r)
	})
}

func faultFor(id string, delay time.Duration) http.HandlerFunc {
	switch id {
	case FaultUnavailable:
		return func(w http.ResponseWriter, r *http.Request) {
			writeProblem(w, r, newProblem(CodeServiceUnavailable, detailUnavailable).withHeader(headerRetryAfter, retryAfterSecond))
		}
	case FaultSlow:
		return func(w http.ResponseWriter, r *http.Request) {
			select {
			case <-time.After(delay):
				writeFakeProduct(w, FaultSlow, string(product.TaxStandard))
			case <-r.Context().Done(): // the client gave up: nothing left to answer
			}
		}
	case FaultRawNotFound:
		return func(w http.ResponseWriter, _ *http.Request) {
			http.Error(w, "404 page not found", http.StatusNotFound)
		}
	case FaultUnknownEnum:
		return func(w http.ResponseWriter, _ *http.Request) {
			writeFakeProduct(w, FaultUnknownEnum, unknownTaxCategory)
		}
	default:
		return nil
	}
}

// writeFakeProduct answers like the real operation, with a fixed body (taxCategory may be outside the contract).
func writeFakeProduct(w http.ResponseWriter, id, taxCategory string) {
	w.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(w).Encode(Product{
		ProductID:   id,
		Name:        "Fault injection",
		SKU:         "FAULT-" + id,
		Status:      string(product.StatusActive),
		TaxCategory: taxCategory,
	}) // the status is already sent; nothing useful to do on a write error
}
