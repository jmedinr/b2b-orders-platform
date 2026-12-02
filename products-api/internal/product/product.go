// Package product is the domain of products-api: what a product is in a market and how it is looked up.
// It knows nothing about HTTP or storage; the Repository it needs is declared here, where it is consumed.
package product

import "errors"

// Market is a country where products are sold.
type Market string

// Markets supported by the platform (contracts/openapi/products-api.yaml, schema Market).
const (
	MarketMX Market = "MX"
	MarketCO Market = "CO"
	MarketPE Market = "PE"
)

// Markets lists every supported market, in contract order.
var Markets = []Market{MarketMX, MarketCO, MarketPE}

// Valid reports whether m is a supported market.
func (m Market) Valid() bool {
	for _, known := range Markets {
		if m == known {
			return true
		}
	}
	return false
}

// Status is the commercial lifecycle of a product. A DISCONTINUED product is still returned: deciding
// whether it can be ordered is a business rule of order-processor, not of the catalogue.
type Status string

// Product statuses.
const (
	StatusActive       Status = "ACTIVE"
	StatusDiscontinued Status = "DISCONTINUED"
)

// TaxCategory is the fiscal classification of a product in a given market. A new value is a breaking change
// for consumers that compute taxes (see the contract), so it is a closed set.
type TaxCategory string

// Tax categories.
const (
	TaxStandard TaxCategory = "STANDARD"
	TaxReduced  TaxCategory = "REDUCED"
	TaxExempt   TaxCategory = "EXEMPT"
)

// Product is a product as sold in one market: the only view consumers get. Cost, margin, supplier and stock
// are internal and never part of it.
type Product struct {
	ID          string
	Name        string
	SKU         string
	Status      Status
	TaxCategory TaxCategory
}

// Listing is a catalogue entry as stored: the product plus the markets where it is sold, each with its own
// fiscal classification.
type Listing struct {
	ID      string
	Name    string
	SKU     string
	Status  Status
	Markets map[Market]TaxCategory
}

// Domain errors. The transport maps them to the business codes of the contract.
var (
	// ErrNotFound: the product does not exist (PRODUCT_NOT_FOUND).
	ErrNotFound = errors.New("product not found")
	// ErrNotAvailableInMarket: the product exists but is not sold in that market (PRODUCT_NOT_AVAILABLE_IN_MARKET).
	ErrNotAvailableInMarket = errors.New("product not available in market")
	// ErrInvalidMarket: the market is not supported. The transport validates it first; this keeps the
	// service safe for any other caller.
	ErrInvalidMarket = errors.New("unsupported market")
)
