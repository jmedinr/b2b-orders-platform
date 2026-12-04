package httpapi

import (
	"net/http"
	"regexp"
	"time"
)

const (
	problemContentType = "application/problem+json"
	problemTypePrefix  = "urn:b2b-orders:problem:"
)

// Generic details for server-side errors: the real cause is logged, never sent to the client.
const (
	detailInternal    = "An unexpected error occurred"
	detailUnavailable = "The service is temporarily unavailable"
	detailRateLimited = "Too many requests, retry later"
	detailRejected    = "The request was rejected"
	detailInvalid     = "The request is invalid"
)

// locationPattern accepts only Huma's own "query.market" / "path.productId" locations: anything else could carry
// client input (e.g. an unknown field name) and is left out.
var locationPattern = regexp.MustCompile(`^(query|path|header)\.[A-Za-z]+$`)

// Fault injection (RF-27): special product ids that simulate the failures order-processor must classify, so
// transient and definitive failures can be shown end to end with Docker Compose, not only with WireMock.
// Enabled only with FAULT_INJECTION_ENABLED=true; off by default and in every test of the real catalogue.
const (
	FaultUnavailable = "PRD-FAIL-503"     // transient: 503 problem with Retry-After
	FaultSlow        = "PRD-SLOW"         // transient: answers later than any consumer read timeout
	FaultRawNotFound = "PRD-FAIL-404-RAW" // definitive: 404 without a contract code (not a business answer)
	FaultUnknownEnum = "PRD-FAIL-ENUM"    // definitive: 200 with a taxCategory outside the contract

	productsPrefix   = "/products/"
	slowFaultDelay   = 3 * time.Second // above consumer read timeouts, below the server write timeout
	retryAfterSecond = "1"

	unknownTaxCategory = "LUXURY" // deliberately outside the contract enum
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

const retryAfterRateLimited = 1 // seconds: the bucket refills continuously, so one second always frees a token

const (
	apiTitle   = "Products API"
	apiVersion = "1.0.0"

	// HealthPath is the liveness endpoint shared by every service of the platform.
	HealthPath = "/health"
	// OpenAPIPath serves the generated specification as /openapi.json and /openapi.yaml.
	OpenAPIPath = "/openapi"

	// serverURL is the address inside the container, as in the agreed contract (dev publishes it on 28081).
	serverURL = "http://localhost:8081"
)

const apiDescription = `Product catalogue per market. Owner: products-api team.
Exposes only what consumers need to price an order. Cost, margin, supplier, stock and
storage identifiers are internal and are never part of this contract.

Compatibility: additive, optional fields keep v1. Incompatible changes ship as /v2 in parallel
(expand and contract). Consumers must ignore unknown fields.
`

// notFoundExample documents the business 404 in the generated specification (examples are mandatory, ADR-003).
var notFoundExample = map[string]any{
	"type":          "urn:b2b-orders:problem:product-not-found",
	"title":         "Product not found",
	"status":        http.StatusNotFound,
	"detail":        "Product PRD-999 does not exist",
	"instance":      "/products/PRD-999",
	"code":          CodeProductNotFound,
	"correlationId": "01J8ZP6M5E4RH0K7Y2N9A3TQWX",
	"timestamp":     "2026-09-18T15:42:10Z",
}

// specHeader marks the exported file as generated, so nobody edits it by hand (ADR-003).
const specHeader = "# GENERATED from the products-api code (Huma types) by `./run.sh openapi`. Do not edit by hand:\n" +
	"# change the code and export again. CI fails if this file differs from the code (ADR-003).\n"
