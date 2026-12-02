// Package memory is an in-memory product.Repository loaded with seed data (assumption S15). Replacing it with a
// database changes only the wiring in main, never the handlers or the contract.
package memory

import (
	"context"
	"maps"

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/product"
)

// Repository is read-only after construction, so it is safe for concurrent use without locks.
type Repository struct {
	listings map[string]product.Listing
}

// NewRepository builds a repository over listings. It keeps its own copies, so later changes by the caller
// cannot alter the catalogue.
func NewRepository(listings []product.Listing) *Repository {
	byID := make(map[string]product.Listing, len(listings))
	for _, l := range listings {
		byID[l.ID] = clone(l)
	}
	return &Repository{listings: byID}
}

// NewSeeded builds a repository with the seed catalogue.
func NewSeeded() *Repository {
	return NewRepository(Seed())
}

// FindByID implements product.Repository. Lookup is exact (case-sensitive).
func (r *Repository) FindByID(ctx context.Context, id string) (product.Listing, error) {
	if err := ctx.Err(); err != nil {
		return product.Listing{}, err
	}
	listing, ok := r.listings[id]
	if !ok {
		return product.Listing{}, product.ErrNotFound
	}
	// A copy: callers can never mutate the shared catalogue through the returned map.
	return clone(listing), nil
}

func clone(l product.Listing) product.Listing {
	l.Markets = maps.Clone(l.Markets)
	return l
}
