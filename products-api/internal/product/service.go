package product

import (
	"context"
	"fmt"
)

// Repository finds catalogue entries. It returns ErrNotFound when the id does not exist and must honour
// ctx (return ctx.Err() once it is done). Ids are case-sensitive: PRD-001 and prd-001 are different products.
type Repository interface {
	FindByID(ctx context.Context, id string) (Listing, error)
}

// Service answers catalogue queries.
type Service struct {
	repo Repository
}

// NewService builds the service over a repository.
func NewService(repo Repository) *Service {
	return &Service{repo: repo}
}

// Get returns the product as sold in market. Errors: ErrInvalidMarket, ErrNotFound, ErrNotAvailableInMarket,
// the context error when ctx is already done (the repository is not called), or a wrapped repository error.
func (s *Service) Get(ctx context.Context, id string, market Market) (Product, error) {
	if err := ctx.Err(); err != nil {
		return Product{}, err
	}
	if !market.Valid() {
		return Product{}, fmt.Errorf("%w: %q", ErrInvalidMarket, market)
	}
	listing, err := s.repo.FindByID(ctx, id)
	if err != nil {
		return Product{}, err
	}
	taxCategory, sold := listing.Markets[market]
	if !sold {
		return Product{}, ErrNotAvailableInMarket
	}
	return Product{
		ID:          listing.ID,
		Name:        listing.Name,
		SKU:         listing.SKU,
		Status:      listing.Status,
		TaxCategory: taxCategory,
	}, nil
}
