package config

import "time"

const (
	defaultPort            = 8081
	maxPort                = 65535
	defaultShutdownTimeout = 10 * time.Second
	defaultRatePerSecond   = 200
)
