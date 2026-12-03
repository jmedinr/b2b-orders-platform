package memory

import "github.com/jmedinr/b2b-orders-platform/products-api/internal/product"

type markets = map[product.Market]product.TaxCategory

// Seed returns the seed catalogue: 12 products over the 3 markets. The same ids are used by the event examples
// (contracts/examples) and the end-to-end tests. PRD-001 and PRD-008 are STANDARD in MX on purpose (assumption
// S16 in docs/architecture-proposal.md): with them, the sample order of the challenge produces exactly its sample
// totals.
//
// It covers every case a consumer must handle: each tax category, a discontinued product, products sold in a
// single market and a category that changes between markets.
func Seed() []product.Listing {
	const (
		mx = product.MarketMX
		co = product.MarketCO
		pe = product.MarketPE

		standard = product.TaxStandard
		reduced  = product.TaxReduced
		exempt   = product.TaxExempt

		active       = product.StatusActive
		discontinued = product.StatusDiscontinued
	)
	return []product.Listing{
		{ID: "PRD-001", Name: "Bebida 600 ml", SKU: "BEB-600-PET", Status: active, Markets: markets{mx: standard, co: standard, pe: standard}},
		{ID: "PRD-002", Name: "Bebida 2 L", SKU: "BEB-2000-PET", Status: active, Markets: markets{mx: standard, co: standard, pe: standard}},
		{ID: "PRD-003", Name: "Agua natural 1 L", SKU: "AGU-1000-PET", Status: active, Markets: markets{mx: exempt, co: exempt, pe: reduced}},
		{ID: "PRD-004", Name: "Leche entera 1 L", SKU: "LAC-1000-TET", Status: active, Markets: markets{mx: exempt, co: reduced, pe: exempt}},
		{ID: "PRD-005", Name: "Jugo de naranja 1 L", SKU: "JUG-1000-TET", Status: active, Markets: markets{mx: reduced, co: reduced, pe: standard}},
		{ID: "PRD-006", Name: "Galletas surtidas 500 g", SKU: "GAL-500-BOL", Status: active, Markets: markets{mx: standard, co: standard}},
		{ID: "PRD-007", Name: "Café molido 250 g", SKU: "CAF-250-BOL", Status: active, Markets: markets{co: reduced, pe: reduced}},
		{ID: "PRD-008", Name: "Bebida energética 473 ml", SKU: "ENE-473-LAT", Status: active, Markets: markets{mx: standard, co: standard, pe: standard}},
		{ID: "PRD-009", Name: "Refresco retornable 355 ml", SKU: "BEB-355-VID", Status: discontinued, Markets: markets{mx: standard, co: standard, pe: standard}},
		{ID: "PRD-010", Name: "Pan de molde 680 g", SKU: "PAN-680-BOL", Status: active, Markets: markets{mx: exempt, pe: exempt}},
		{ID: "PRD-011", Name: "Aceite vegetal 1 L", SKU: "ACE-1000-PET", Status: active, Markets: markets{pe: reduced}},
		{ID: "PRD-012", Name: "Arroz 1 kg", SKU: "ARR-1000-BOL", Status: active, Markets: markets{co: exempt}},
	}
}
