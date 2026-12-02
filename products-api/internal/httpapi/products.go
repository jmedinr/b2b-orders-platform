package httpapi

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"strconv"

	"github.com/danielgtaylor/huma/v2"

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/product"
)

// ProductGetter is what the transport needs from the domain (implemented by *product.Service).
type ProductGetter interface {
	Get(ctx context.Context, id string, market product.Market) (product.Product, error)
}

type getProductInput struct {
	ProductID string `path:"productId" minLength:"1" maxLength:"64" pattern:"^[A-Za-z0-9_-]+$" doc:"Product id. Case-sensitive."`
	Market    string `query:"market" required:"true" enum:"MX,CO,PE" doc:"Market where the product is sold."`
	// Traceability headers are documented but never validated here: a header that only feeds the logs must not
	// turn a request into a definitive 400. The correlation middleware sanitises them (replaces or drops).
	CorrelationID string `header:"X-Correlation-Id" doc:"Propagated correlation identifier. order-processor sends the incoming eventId. Values that are not 1-128 safe characters are replaced by a generated one."`
	OrderID       string `header:"X-Order-Id" doc:"Order being processed, for log correlation only. Has no effect on the response; values that are not 1-64 safe characters are ignored."`
}

// Product is the response body. The type name is the schema name in the generated specification.
type Product struct {
	_           struct{} `additionalProperties:"true"`
	ProductID   string   `json:"productId" example:"PRD-001"`
	Name        string   `json:"name" example:"Bebida 600 ml"`
	SKU         string   `json:"sku" example:"BEB-600-PET"`
	Status      string   `json:"status" enum:"ACTIVE,DISCONTINUED" example:"ACTIVE"`
	TaxCategory string   `json:"taxCategory" enum:"STANDARD,REDUCED,EXEMPT" example:"STANDARD" doc:"Fiscal classification in the requested market. A new value is a breaking change for consumers that compute taxes and requires coordination before it is emitted."`
}

type getProductOutput struct {
	CorrelationID string `header:"X-Correlation-Id" doc:"Correlation identifier echoed back (or generated when absent)."`
	Body          Product
}

func registerProducts(api huma.API, products ProductGetter, logger *slog.Logger) {
	responses := withSuccess("Product found and sold in the requested market.", errorResponses(api, map[int]string{
		http.StatusBadRequest: "Invalid request parameters (code INVALID_PARAMETER). Definitive, never retried.",
		http.StatusNotFound: "Business not-found. `code` is PRODUCT_NOT_FOUND (unknown product) or " +
			"PRODUCT_NOT_AVAILABLE_IN_MARKET (exists but is not sold in that market). A 404 without one of " +
			"these codes is NOT a business answer (e.g. wrong route).",
		http.StatusTooManyRequests:     "Temporary rate limit. Retryable; honour Retry-After when present.",
		http.StatusInternalServerError: "Unexpected server error. Treated as transient and retryable.",
		http.StatusServiceUnavailable:  "Temporarily unavailable. Retryable; honour Retry-After when present.",
	}))
	responses[strconv.Itoa(http.StatusNotFound)].Content[problemContentType].Example = notFoundExample

	huma.Register(api, huma.Operation{
		OperationID: "getProduct",
		Method:      http.MethodGet,
		Path:        "/products/{productId}",
		Summary:     "Get a product as sold in a given market",
		Responses:   responses,
	}, func(ctx context.Context, in *getProductInput) (*getProductOutput, error) {
		p, err := products.Get(ctx, in.ProductID, product.Market(in.Market))
		if err != nil {
			return nil, productProblem(ctx, logger, in.ProductID, err)
		}
		return &getProductOutput{
			CorrelationID: CorrelationID(ctx),
			Body: Product{
				ProductID:   p.ID,
				Name:        p.Name,
				SKU:         p.SKU,
				Status:      string(p.Status),
				TaxCategory: string(p.TaxCategory),
			},
		}, nil
	})
}

// productProblem maps a domain error to the contract. Anything unexpected is logged here and answered with a
// generic 500, so internal details never reach the client.
func productProblem(ctx context.Context, logger *slog.Logger, id string, err error) *Problem {
	switch {
	case errors.Is(err, product.ErrNotFound):
		return newProblem(CodeProductNotFound, "Product "+id+" does not exist")
	case errors.Is(err, product.ErrNotAvailableInMarket):
		return newProblem(CodeProductNotAvailableInMarket, "Product "+id+" is not sold in the requested market")
	case errors.Is(err, product.ErrInvalidMarket):
		return newProblem(CodeInvalidParameter, "Unsupported market")
	case errors.Is(err, context.Canceled), errors.Is(err, context.DeadlineExceeded):
		return newProblem(CodeServiceUnavailable, detailUnavailable)
	default:
		logger.ErrorContext(ctx, "product lookup failed",
			slog.String("error", err.Error()), slog.String("correlationId", CorrelationID(ctx)))
		return newProblem(CodeInternalError, detailInternal)
	}
}

// withSuccess adds the description of the 200 response; Huma fills in its schema and headers.
func withSuccess(description string, responses map[string]*huma.Response) map[string]*huma.Response {
	responses[strconv.Itoa(http.StatusOK)] = &huma.Response{Description: description}
	return responses
}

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
