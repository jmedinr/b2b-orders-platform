package httpapi

import (
	"reflect"
	"regexp"
	"strings"
	"testing"

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/product"
	"github.com/jmedinr/b2b-orders-platform/products-api/internal/storage/memory"
)

func inputTag(t *testing.T, field, key string) string {
	t.Helper()
	f, ok := reflect.TypeOf(getProductInput{}).FieldByName(field)
	if !ok {
		t.Fatalf("getProductInput has no field %s", field)
	}
	return f.Tag.Get(key)
}

func TestMarketEnumTagMatchesDomainMarkets(t *testing.T) {
	names := make([]string, 0, len(product.Markets))
	for _, m := range product.Markets {
		names = append(names, string(m))
	}
	if got, want := inputTag(t, "Market", "enum"), strings.Join(names, ","); got != want {
		t.Fatalf("market enum tag = %q, domain markets = %q", got, want)
	}
}

func TestProductIDPatternAcceptsCatalogueAndFaultIDsAndRejectsUnsafeOnes(t *testing.T) {
	pattern := regexp.MustCompile(inputTag(t, "ProductID", "pattern"))
	ids := []string{FaultUnavailable, FaultSlow, FaultRawNotFound, FaultUnknownEnum}
	for _, l := range memory.Seed() {
		ids = append(ids, l.ID)
	}
	for _, id := range ids {
		if !pattern.MatchString(id) {
			t.Errorf("id %q should match the pattern", id)
		}
	}
	for _, id := range []string{"PRD 001", "PRD/001", "PRD<001>", "PRD-001\n"} {
		if pattern.MatchString(id) {
			t.Errorf("id %q should not match the pattern", id)
		}
	}
}
