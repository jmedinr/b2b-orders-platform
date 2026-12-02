module github.com/jmedinr/b2b-orders-platform/products-api

// Minimum Go version: 1.26.10, required by Huma v2.41 (the 1.26 and 1.27 lines receive security fixes); the
// image builds with 1.27.
go 1.26.10

require (
	github.com/danielgtaylor/huma/v2 v2.41.0
	go.yaml.in/yaml/v3 v3.0.6
)
