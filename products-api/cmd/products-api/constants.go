package main

import "time"

const (
	serviceName = "products-api"
	version     = "1.0.0"

	readHeaderTimeout  = 2 * time.Second
	readTimeout        = 5 * time.Second
	writeTimeout       = 10 * time.Second
	idleTimeout        = 60 * time.Second
	maxHeaderBytes     = 16 << 10 // 16 KiB: GET-only API, no reason to accept the 1 MiB default
	healthcheckTimeout = 2 * time.Second

	healthcheckCommand = "healthcheck"
	openapiCommand     = "openapi"
)
