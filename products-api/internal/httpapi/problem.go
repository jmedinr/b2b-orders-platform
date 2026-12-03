package httpapi

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"regexp"
	"strings"
	"time"

	"github.com/danielgtaylor/huma/v2"
)

const (
	problemContentType = "application/problem+json"
	problemTypePrefix  = "urn:b2b-orders:problem:"
)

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

// Problem is an RFC 9457 problem details body, extended with code, correlationId and timestamp. It is the only
// error body the service emits, including Huma's own validation errors (see init).
type Problem struct {
	_             struct{} `additionalProperties:"true"`
	Type          string   `json:"type" doc:"URN identifying the problem type." example:"urn:b2b-orders:problem:product-not-found"`
	Title         string   `json:"title" doc:"Short, human-readable summary. Stable per type."`
	Status        int      `json:"status" doc:"HTTP status code, repeated for convenience."`
	Detail        string   `json:"detail,omitempty" doc:"Human-readable explanation for this occurrence. Never contains secrets or PII."`
	Instance      string   `json:"instance,omitempty" doc:"Request path that produced the problem."`
	Code          Code     `json:"code" doc:"Stable machine-readable error code. Consumers branch on code, never on title or detail." example:"PRODUCT_NOT_FOUND"`
	CorrelationID string   `json:"correlationId" doc:"Value of the incoming X-Correlation-Id header, or a generated one."`
	Timestamp     string   `json:"timestamp" format:"date-time"`

	headers http.Header
}

func newProblem(code Code, detail string) *Problem {
	kind := problemKinds[code]
	return &Problem{
		Type:   problemTypePrefix + strings.ReplaceAll(strings.ToLower(string(code)), "_", "-"),
		Title:  kind.title,
		Status: kind.status,
		Detail: detail,
		Code:   code,
	}
}

// TransformSchema implements huma.SchemaTransformer: status is a plain integer in the shared standard, without
// the int64 format Huma derives from Go's int.
func (Problem) TransformSchema(_ huma.Registry, s *huma.Schema) *huma.Schema {
	if status, ok := s.Properties["status"]; ok {
		status.Format = ""
	}
	return s
}

// withHeader adds a response header (e.g. Retry-After) to the problem.
func (p *Problem) withHeader(name, value string) *Problem {
	if p.headers == nil {
		p.headers = http.Header{}
	}
	p.headers.Set(name, value)
	return p
}

// Error implements error and huma.StatusError.
func (p *Problem) Error() string { return p.Detail }

// GetStatus implements huma.StatusError.
func (p *Problem) GetStatus() int { return p.Status }

// GetHeaders implements huma.HeadersError.
func (p *Problem) GetHeaders() http.Header { return p.headers }

// ContentType implements huma.ContentTypeFilter: problems are served as application/problem+json.
func (p *Problem) ContentType(string) string { return problemContentType }

// fromHumaError maps an error raised by Huma itself (validation, content negotiation) to the shared standard.
// Validation fails with 422 by default; the agreed contract answers 400 INVALID_PARAMETER. Details are generic
// and stable: neither Huma's messages (they quote rules, patterns and rejected values) nor causes are echoed.
func fromHumaError(status int, _ string, errs ...error) huma.StatusError {
	switch {
	case status == http.StatusBadRequest || status == http.StatusUnprocessableEntity:
		return newProblem(CodeInvalidParameter, validationDetail(errs))
	case status == http.StatusTooManyRequests:
		return newProblem(CodeRateLimited, detailRateLimited)
	case status == http.StatusServiceUnavailable:
		return newProblem(CodeServiceUnavailable, detailUnavailable)
	case status >= http.StatusInternalServerError:
		return newProblem(CodeInternalError, detailInternal)
	default:
		p := newProblem(CodeRequestRejected, detailRejected)
		p.Status = status
		p.Title = http.StatusText(status)
		return p
	}
}

// validationDetail names where each input failed ("query.market is invalid"), never why or with which value.
func validationDetail(errs []error) string {
	locations := make([]string, 0, len(errs))
	for _, err := range errs {
		var d huma.ErrorDetailer
		if errors.As(err, &d) && locationPattern.MatchString(d.ErrorDetail().Location) {
			locations = append(locations, d.ErrorDetail().Location)
		}
	}
	if len(locations) == 0 {
		return detailInvalid
	}
	return strings.Join(locations, ", ") + " is invalid"
}

func init() {
	// huma.NewError is a package-level hook with no per-API option: it must be set before any API is created so
	// Huma's own errors and the error schema of the generated OpenAPI follow the shared standard.
	huma.NewError = fromHumaError
}

// enrichProblems is a Huma transformer: it completes every problem with what only the request knows.
func enrichProblems(ctx huma.Context, _ string, v any) (any, error) {
	if p, ok := v.(*Problem); ok {
		u := ctx.URL()
		completeProblem(ctx.Context(), p, u.EscapedPath())
	}
	return v, nil
}

func completeProblem(ctx context.Context, p *Problem, path string) {
	if p.CorrelationID == "" {
		p.CorrelationID = CorrelationID(ctx)
	}
	if p.Instance == "" {
		p.Instance = path // escaped form: decoded client input (e.g. %3C, %0A) is never echoed back
	}
	if p.Timestamp == "" {
		p.Timestamp = time.Now().UTC().Format(time.RFC3339)
	}
}

// writeProblem writes a problem outside Huma (recover middleware, fault injection on raw net/http).
func writeProblem(w http.ResponseWriter, r *http.Request, p *Problem) {
	completeProblem(r.Context(), p, r.URL.EscapedPath())
	for name, values := range p.headers {
		for _, v := range values {
			w.Header().Add(name, v)
		}
	}
	w.Header().Set("Content-Type", problemContentType)
	w.WriteHeader(p.Status)
	_ = json.NewEncoder(w).Encode(p) // the status is already sent; nothing useful to do on a write error
}
