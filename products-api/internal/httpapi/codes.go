package httpapi

import "net/http"

// Code is a stable, machine-readable error code of the shared error standard (contracts/openapi/common/problem.yaml).
// Consumers branch on it, never on title or detail.
type Code string

// Error codes emitted by products-api.
const (
	CodeInvalidParameter            Code = "INVALID_PARAMETER"
	CodeProductNotFound             Code = "PRODUCT_NOT_FOUND"
	CodeProductNotAvailableInMarket Code = "PRODUCT_NOT_AVAILABLE_IN_MARKET"
	CodeRateLimited                 Code = "RATE_LIMITED"
	CodeInternalError               Code = "INTERNAL_ERROR"
	CodeServiceUnavailable          Code = "SERVICE_UNAVAILABLE"
	// CodeRequestRejected covers any other 4xx Huma may raise (none today on this GET-only API): the original
	// status is kept, so it can never be mistaken for a 400 or a business 404.
	CodeRequestRejected Code = "REQUEST_REJECTED"
)

// problemKind is what never changes between occurrences of a code: its status and title.
type problemKind struct {
	status int
	title  string
}

var problemKinds = map[Code]problemKind{
	CodeInvalidParameter:            {http.StatusBadRequest, "Invalid parameter"},
	CodeProductNotFound:             {http.StatusNotFound, "Product not found"},
	CodeProductNotAvailableInMarket: {http.StatusNotFound, "Product not available in market"},
	CodeRateLimited:                 {http.StatusTooManyRequests, "Too many requests"},
	CodeInternalError:               {http.StatusInternalServerError, "Internal error"},
	CodeServiceUnavailable:          {http.StatusServiceUnavailable, "Service unavailable"},
	CodeRequestRejected:             {http.StatusBadRequest, "Request rejected"}, // status replaced per occurrence
}
