package httpapi

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"path/filepath"
	"testing"

	"github.com/danielgtaylor/huma/v2"
	"go.yaml.in/yaml/v3"
)

var (
	errUnexpected = errors.New("unexpected storage failure")
	errCancelled  = context.Canceled
)

func discardLogger() *slog.Logger { return slog.New(slog.DiscardHandler) }

// Contract files live at the repository root; tests run from products-api/internal/httpapi.
var contractsDir = filepath.Join("..", "..", "..", "contracts", "openapi")

// The committed specification must be exactly what the code generates (ADR-003, drift detection).
func TestCommittedSpecMatchesTheCode(t *testing.T) {
	committed, err := os.ReadFile(filepath.Join(contractsDir, "products-api.yaml"))
	if err != nil {
		t.Fatalf("read committed spec: %v", err)
	}
	generated, err := SpecYAML()
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(committed, generated) {
		t.Fatal("contracts/openapi/products-api.yaml differs from the code: run ./run.sh openapi and review the diff")
	}
}

// Generated specs carry their own copy of the error schema, so real error bodies are validated against the
// shared standard (contracts/openapi/common/problem.yaml) to keep the three services aligned (ADR-003).
func TestErrorsFollowTheSharedProblemStandard(t *testing.T) {
	registry, schema := loadSharedProblemSchema(t)
	cases := map[string]struct {
		router http.Handler
		target string
	}{
		"400":   {seededRouter(), "/products/PRD-001?market=US"},
		"404":   {seededRouter(), "/products/PRD-999?market=MX"},
		"500":   {NewRouter(discardLogger(), stubGetter{err: errUnexpected}), productPath},
		"503":   {NewRouter(discardLogger(), stubGetter{err: errCancelled}), productPath},
		"panic": {NewRouter(discardLogger(), stubGetter{panicked: true}), productPath},
	}
	for name, tc := range cases {
		t.Run(name, func(t *testing.T) {
			rec := get(t, tc.router, tc.target)
			var body any
			if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
				t.Fatalf("invalid JSON: %v", err)
			}
			res := &huma.ValidateResult{}
			huma.Validate(registry, schema, huma.NewPathBuffer(nil, 0), huma.ModeReadFromServer, body, res)
			for _, err := range res.Errors {
				t.Errorf("%s does not follow common/problem.yaml: %v", rec.Body.String(), err)
			}
		})
	}
}

func loadSharedProblemSchema(t *testing.T) (huma.Registry, *huma.Schema) {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join(contractsDir, "common", "problem.yaml"))
	if err != nil {
		t.Fatalf("read shared problem schema: %v", err)
	}
	var doc struct {
		Components struct {
			Schemas map[string]any `yaml:"schemas"`
		} `yaml:"components"`
	}
	if err := yaml.Unmarshal(raw, &doc); err != nil {
		t.Fatalf("parse problem.yaml: %v", err)
	}
	asJSON, err := json.Marshal(doc.Components.Schemas["Problem"])
	if err != nil {
		t.Fatal(err)
	}
	schema := &huma.Schema{}
	if err := json.Unmarshal(asJSON, schema); err != nil {
		t.Fatalf("load Problem schema: %v", err)
	}
	return huma.NewMapRegistry("#/components/schemas/", huma.DefaultSchemaNamer), schema
}
