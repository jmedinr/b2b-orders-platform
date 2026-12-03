package httpapi

import (
	"context"

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/product"
)

// Option configures the router.
type Option func(*routerOptions)

type routerOptions struct {
	faultInjection bool
	ratePerSecond  int
}

// Health is the liveness body. The type name is the schema name in the generated specification.
type Health struct {
	_      struct{} `additionalProperties:"true"`
	Status string   `json:"status" enum:"UP"`
}

type healthOutput struct {
	Body Health
}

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
