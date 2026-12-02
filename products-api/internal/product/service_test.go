package product_test

import (
	"context"
	"errors"
	"testing"

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/product"
)

// fakeRepo records whether it was called, so tests can prove a cancelled request never reaches storage.
type fakeRepo struct {
	listings map[string]product.Listing
	err      error
	called   bool
}

func (f *fakeRepo) FindByID(_ context.Context, id string) (product.Listing, error) {
	f.called = true
	if f.err != nil {
		return product.Listing{}, f.err
	}
	listing, ok := f.listings[id]
	if !ok {
		return product.Listing{}, product.ErrNotFound
	}
	return listing, nil
}

func newFakeRepo() *fakeRepo {
	return &fakeRepo{listings: map[string]product.Listing{
		"PRD-001": {
			ID: "PRD-001", Name: "Bebida 600 ml", SKU: "BEB-600-PET", Status: product.StatusActive,
			Markets: map[product.Market]product.TaxCategory{
				product.MarketMX: product.TaxStandard,
				product.MarketCO: product.TaxReduced,
			},
		},
	}}
}

func TestGet(t *testing.T) {
	tests := []struct {
		name    string
		id      string
		market  product.Market
		want    product.Product
		wantErr error
	}{
		{
			name:   "sold in the market",
			id:     "PRD-001",
			market: product.MarketMX,
			want: product.Product{ID: "PRD-001", Name: "Bebida 600 ml", SKU: "BEB-600-PET",
				Status: product.StatusActive, TaxCategory: product.TaxStandard},
		},
		{
			name:   "tax category depends on the market",
			id:     "PRD-001",
			market: product.MarketCO,
			want: product.Product{ID: "PRD-001", Name: "Bebida 600 ml", SKU: "BEB-600-PET",
				Status: product.StatusActive, TaxCategory: product.TaxReduced},
		},
		{name: "exists but not sold in the market", id: "PRD-001", market: product.MarketPE, wantErr: product.ErrNotAvailableInMarket},
		{name: "unknown product", id: "PRD-999", market: product.MarketMX, wantErr: product.ErrNotFound},
		{name: "ids are case-sensitive", id: "prd-001", market: product.MarketMX, wantErr: product.ErrNotFound},
		{name: "unsupported market", id: "PRD-001", market: "US", wantErr: product.ErrInvalidMarket},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got, err := product.NewService(newFakeRepo()).Get(context.Background(), tt.id, tt.market)
			if !errors.Is(err, tt.wantErr) {
				t.Fatalf("err = %v, want %v", err, tt.wantErr)
			}
			if got != tt.want {
				t.Fatalf("product = %+v, want %+v", got, tt.want)
			}
		})
	}
}

func TestGetWithCancelledContextDoesNotReachRepository(t *testing.T) {
	repo := newFakeRepo()
	ctx, cancel := context.WithCancel(context.Background())
	cancel()

	_, err := product.NewService(repo).Get(ctx, "PRD-001", product.MarketMX)

	if !errors.Is(err, context.Canceled) {
		t.Fatalf("err = %v, want context.Canceled", err)
	}
	if repo.called {
		t.Fatal("repository was called with a cancelled context")
	}
}

func TestGetPropagatesRepositoryErrors(t *testing.T) {
	storageErr := errors.New("storage unavailable")
	repo := newFakeRepo()
	repo.err = storageErr

	_, err := product.NewService(repo).Get(context.Background(), "PRD-001", product.MarketMX)

	if !errors.Is(err, storageErr) {
		t.Fatalf("err = %v, want %v", err, storageErr)
	}
}

func TestMarketValid(t *testing.T) {
	for _, m := range product.Markets {
		if !m.Valid() {
			t.Errorf("%s should be valid", m)
		}
	}
	for _, m := range []product.Market{"", "mx", "US"} {
		if m.Valid() {
			t.Errorf("%q should be invalid", m)
		}
	}
}
