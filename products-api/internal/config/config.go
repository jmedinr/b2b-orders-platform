// Package config reads and validates the service configuration from the environment. It fails fast:
// an invalid value stops the service at startup instead of surfacing later at runtime.
package config

import (
	"fmt"
	"os"
	"strconv"
	"time"
)

const (
	defaultPort            = 8081
	maxPort                = 65535
	defaultShutdownTimeout = 10 * time.Second
)

// Config is the validated configuration of products-api.
type Config struct {
	Port            int
	ShutdownTimeout time.Duration
}

// Load reads the configuration using lookup (os.LookupEnv in production, a stub in tests).
func Load(lookup func(string) (string, bool)) (Config, error) {
	port, err := portFrom(lookup, "PORT", defaultPort)
	if err != nil {
		return Config{}, err
	}
	shutdownTimeout, err := durationFrom(lookup, "SHUTDOWN_TIMEOUT", defaultShutdownTimeout)
	if err != nil {
		return Config{}, err
	}
	return Config{Port: port, ShutdownTimeout: shutdownTimeout}, nil
}

// FromEnv loads the configuration from the process environment.
func FromEnv() (Config, error) {
	return Load(os.LookupEnv)
}

func portFrom(lookup func(string) (string, bool), key string, fallback int) (int, error) {
	raw, ok := lookup(key)
	if !ok || raw == "" {
		return fallback, nil
	}
	value, err := strconv.Atoi(raw)
	if err != nil || value <= 0 || value > maxPort {
		return 0, fmt.Errorf("%s must be an integer between 1 and %d, got %q", key, maxPort, raw)
	}
	return value, nil
}

func durationFrom(lookup func(string) (string, bool), key string, fallback time.Duration) (time.Duration, error) {
	raw, ok := lookup(key)
	if !ok || raw == "" {
		return fallback, nil
	}
	value, err := time.ParseDuration(raw)
	if err != nil || value <= 0 {
		return 0, fmt.Errorf("%s must be a positive duration (e.g. 10s), got %q", key, raw)
	}
	return value, nil
}
