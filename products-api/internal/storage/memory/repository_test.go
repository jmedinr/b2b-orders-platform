package memory_test

import (
	"context"
	"errors"
	"testing"

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/product"
	"github.com/jmedinr/b2b-orders-platform/products-api/internal/storage/memory"
)

const (
	minSeedProducts = 10
	enumCount       = 3 // markets and tax categories in the contract
)

func TestFindByID(t *testing.T) {
	repo := memory.NewSeeded()

	got, err := repo.FindByID(context.Background(), "PRD-001")
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if got.SKU != "BEB-600-PET" || got.Markets[product.MarketMX] != product.TaxStandard {
		t.Fatalf("unexpected listing: %+v", got)
	}

	if _, err := repo.FindByID(context.Background(), "prd-001"); !errors.Is(err, product.ErrNotFound) {
		t.Fatalf("lookup must be case-sensitive, err = %v", err)
	}
	if _, err := repo.FindByID(context.Background(), "PRD-999"); !errors.Is(err, product.ErrNotFound) {
		t.Fatalf("err = %v, want ErrNotFound", err)
	}
}

func TestFindByIDHonoursCancelledContext(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if _, err := memory.NewSeeded().FindByID(ctx, "PRD-001"); !errors.Is(err, context.Canceled) {
		t.Fatalf("err = %v, want context.Canceled", err)
	}
}

func TestCallersCannotMutateTheCatalogue(t *testing.T) {
	seed := memory.Seed()
	repo := memory.NewRepository(seed)

	seed[0].Markets[product.MarketMX] = product.TaxExempt // caller mutates its input after construction
	got, _ := repo.FindByID(context.Background(), seed[0].ID)
	got.Markets[product.MarketMX] = product.TaxExempt // caller mutates the returned listing

	again, _ := repo.FindByID(context.Background(), seed[0].ID)
	if again.Markets[product.MarketMX] != product.TaxStandard {
		t.Fatal("the catalogue was mutated through a caller's map")
	}
}

// The seed is shared with the event examples and the golden test of order-processor (S16).
func TestSeedMeetsTheAgreedData(t *testing.T) {
	seed := memory.Seed()
	if len(seed) < minSeedProducts {
		t.Fatalf("seed has %d products, want at least %d", len(seed), minSeedProducts)
	}

	markets := map[product.Market]bool{}
	categories := map[product.TaxCategory]bool{}
	ids := map[string]bool{}
	discontinued := false
	for _, l := range seed {
		if ids[l.ID] {
			t.Errorf("duplicate id %s", l.ID)
		}
		ids[l.ID] = true
		discontinued = discontinued || l.Status == product.StatusDiscontinued
		for m, c := range l.Markets {
			markets[m] = true
			categories[c] = true
		}
	}
	if len(markets) != enumCount || len(categories) != enumCount {
		t.Errorf("seed covers %d markets and %d tax categories, want %d of each", len(markets), len(categories), enumCount)
	}
	if !discontinued {
		t.Error("seed has no discontinued product")
	}

	repo := memory.NewRepository(seed)
	for _, id := range []string{"PRD-001", "PRD-008"} {
		l, err := repo.FindByID(context.Background(), id)
		if err != nil || l.Status != product.StatusActive || l.Markets[product.MarketMX] != product.TaxStandard {
			t.Errorf("%s must be ACTIVE and STANDARD in MX (S16), got %+v, %v", id, l, err)
		}
	}
}
