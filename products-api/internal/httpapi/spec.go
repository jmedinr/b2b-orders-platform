package httpapi

import (
	"bytes"
	"fmt"
)

// SpecYAML returns the OpenAPI specification generated from the code, as committed in
// contracts/openapi/products-api.yaml.
func SpecYAML() ([]byte, error) {
	body, err := NewAPI().OpenAPI().YAML()
	if err != nil {
		return nil, fmt.Errorf("render OpenAPI: %w", err)
	}
	var out bytes.Buffer
	out.WriteString(specHeader)
	out.Write(body)
	return out.Bytes(), nil
}
