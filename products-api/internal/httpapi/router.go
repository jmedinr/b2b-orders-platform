// Package httpapi is the HTTP transport of products-api: Huma operations on the standard ServeMux (ADR-003),
// net/http middleware and the shared error standard. It knows nothing about how products are stored.
package httpapi

import (
	"context"
	"log/slog"
	"net/http"
	"reflect"
	"strconv"
	"time"

	"github.com/danielgtaylor/huma/v2"
	"github.com/danielgtaylor/huma/v2/adapters/humago"
)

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

// Option configures the router.
type Option func(*routerOptions)

type routerOptions struct {
	faultInjection bool
	ratePerSecond  int
}

// WithRateLimit limits the whole instance to perSecond requests per second (burst included); 429 beyond it.
func WithRateLimit(perSecond int) Option {
	return func(o *routerOptions) { o.ratePerSecond = perSecond }
}

// WithFaultInjection enables the fault ids (RF-27).
func WithFaultInjection() Option {
	return func(o *routerOptions) { o.faultInjection = true }
}

// NewRouter wires every route of the service and its middleware.
func NewRouter(logger *slog.Logger, products ProductGetter, opts ...Option) http.Handler {
	var options routerOptions
	for _, opt := range opts {
		opt(&options)
	}
	mux := http.NewServeMux()
	buildAPI(mux, products, logger)

	var handler http.Handler = mux
	if options.faultInjection {
		handler = withFaults(logger, slowFaultDelay, handler)
	}
	if options.ratePerSecond > 0 {
		handler = withRateLimit(newTokenBucket(options.ratePerSecond, time.Now), handler)
	}
	// Security headers and correlation first, so every response, log line and problem carries them; recover
	// innermost, so the access log records a recovered panic as the 500 it became.
	return withSecurityHeaders(withCorrelation(withAccessLog(logger, withRecover(logger, handler))))
}

// NewAPI builds the API without serving it: used to export the specification (ADR-003). It is never served,
// so it needs no product source; its routes are NewRouter's because both use buildAPI.
func NewAPI() huma.API {
	return buildAPI(http.NewServeMux(), nil, slog.New(slog.DiscardHandler))
}

// buildAPI is the single place where operations are registered, so the served and the exported specifications
// cannot diverge.
func buildAPI(mux *http.ServeMux, products ProductGetter, logger *slog.Logger) huma.API {
	api := humago.New(mux, newConfig())
	registerHealth(api)
	registerProducts(api, products, logger)
	return api
}

func newConfig() huma.Config {
	config := huma.DefaultConfig(apiTitle, apiVersion)
	config.Info.Description = apiDescription
	config.Servers = []*huma.Server{{URL: serverURL}}
	// No authentication between internal services in the local environment (assumption S14). Production:
	// mTLS / service mesh identity. Declared explicitly so it is a decision, not an omission.
	config.Security = []map[string][]string{}
	config.OpenAPIPath = OpenAPIPath
	config.DocsPath = ""    // no documentation UI in the container
	config.SchemasPath = "" // nor schema routes
	// Drop the default hooks: they add a `$schema` field to bodies and a `Link` header, which are not part of
	// the agreed contract.
	config.CreateHooks = nil
	config.Transformers = []huma.Transformer{enrichProblems}
	return config
}

// Health is the liveness body. The type name is the schema name in the generated specification.
type Health struct {
	_      struct{} `additionalProperties:"true"`
	Status string   `json:"status" enum:"UP"`
}

type healthOutput struct {
	Body Health
}

func registerHealth(api huma.API) {
	huma.Register(api, huma.Operation{
		OperationID: "health",
		Method:      http.MethodGet,
		Path:        HealthPath,
		Summary:     "Liveness check",
		Responses:   map[string]*huma.Response{"200": {Description: "Service is up."}},
	}, func(context.Context, *struct{}) (*healthOutput, error) {
		return &healthOutput{Body: Health{Status: "UP"}}, nil
	})
	// Huma documents a generic `default` error when an operation declares none; health has no error body.
	delete(api.OpenAPI().Paths[HealthPath].Get.Responses, "default")
}

// errorResponses declares the error responses of an operation with the shared problem schema and the
// X-Correlation-Id header (plus Retry-After on the retryable 429 and 503), as the agreed contract does.
func errorResponses(api huma.API, descriptions map[int]string) map[string]*huma.Response {
	registry := api.OpenAPI().Components.Schemas
	problemSchema := registry.Schema(reflect.TypeFor[Problem](), true, "Problem")
	responses := make(map[string]*huma.Response, len(descriptions))
	for status, description := range descriptions {
		headers := map[string]*huma.Param{headerCorrelationID: correlationHeader()}
		if status == http.StatusTooManyRequests || status == http.StatusServiceUnavailable {
			headers[headerRetryAfter] = retryAfterHeader()
		}
		responses[strconv.Itoa(status)] = &huma.Response{
			Description: description,
			Headers:     headers,
			Content:     map[string]*huma.MediaType{problemContentType: {Schema: problemSchema}},
		}
	}
	return responses
}

func correlationHeader() *huma.Header {
	return &huma.Header{
		Description: "Correlation identifier echoed back (or generated when absent).",
		Schema:      &huma.Schema{Type: huma.TypeString},
	}
}

func retryAfterHeader() *huma.Header {
	return &huma.Header{
		Description: "Seconds to wait or an HTTP-date (RFC 9110). Consumers cap the wait at 2 s.",
		Schema: &huma.Schema{OneOf: []*huma.Schema{
			{Type: huma.TypeInteger, Minimum: new(float64)},
			{Type: huma.TypeString, Description: `HTTP-date, e.g. "Wed, 21 Oct 2026 07:28:00 GMT"`},
		}},
	}
}
