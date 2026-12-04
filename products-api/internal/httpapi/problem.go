package httpapi

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"strings"
	"time"

	"github.com/danielgtaylor/huma/v2"
)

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

// withProblemRouting answers the ServeMux's own "no route" (404) and "wrong method" (405, Allow kept) with the
// shared problem standard instead of its plain-text bodies. Only requests no pattern matched are intercepted.
func withProblemRouting(mux *http.ServeMux) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// Handler does not fill in path values, so only the lookup is used here and the mux serves the request.
		if _, pattern := mux.Handler(r); pattern != "" {
			mux.ServeHTTP(w, r)
			return
		}
		mux.ServeHTTP(&unmatchedRouteWriter{ResponseWriter: w, request: r}, r)
	})
}

// unmatchedRouteWriter swaps the mux's plain-text 404/405 for a problem; any other status passes through.
type unmatchedRouteWriter struct {
	http.ResponseWriter
	request *http.Request
	problem bool
}

func (u *unmatchedRouteWriter) WriteHeader(status int) {
	if status != http.StatusNotFound && status != http.StatusMethodNotAllowed {
		u.ResponseWriter.WriteHeader(status)
		return
	}
	u.problem = true
	h := u.ResponseWriter.Header()
	h.Del("Content-Length")
	p := newProblem(CodeRequestRejected, detailRejected)
	p.Status = status
	p.Title = http.StatusText(status)
	writeProblem(u.ResponseWriter, u.request, p)
}

func (u *unmatchedRouteWriter) Write(b []byte) (int, error) {
	if u.problem {
		return len(b), nil
	}
	return u.ResponseWriter.Write(b)
}
