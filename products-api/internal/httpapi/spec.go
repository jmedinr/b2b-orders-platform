package httpapi

import (
	"bytes"
	"fmt"
)

// specHeader marks the exported file as generated, so nobody edits it by hand (ADR-003).
const specHeader = "# GENERATED from the products-api code (Huma types) by `./run.sh openapi`. Do not edit by hand:\n" +
	"# change the code and export again. CI fails if this file differs from the code (ADR-003).\n"

// SpecYAML returns the OpenAPI specification generated from the code, as committed in
// contracts/openapi/products-api.yaml.
func SpecYAML() ([]byte, error) {
	body, err := NewAPI(nil).OpenAPI().YAML()
	if err != nil {
		return nil, fmt.Errorf("render OpenAPI: %w", err)
	}
	var out bytes.Buffer
	out.WriteString(specHeader)
	out.Write(body)
	return out.Bytes(), nil
}
