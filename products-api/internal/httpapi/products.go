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
