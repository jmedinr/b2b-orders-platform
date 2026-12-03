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
	defaultRatePerSecond   = 200
)

// Config is the validated configuration of products-api.
type Config struct {
	Port            int
	ShutdownTimeout time.Duration
	// FaultInjection enables the special product ids that simulate failures (RF-27). Off by default.
	FaultInjection bool
	// RatePerSecond is the global request rate limit of the instance (burst included).
	RatePerSecond int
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
	faultInjection, err := boolFrom(lookup, "FAULT_INJECTION_ENABLED", false)
	if err != nil {
		return Config{}, err
	}
	ratePerSecond, err := positiveIntFrom(lookup, "RATE_LIMIT_PER_SECOND", defaultRatePerSecond)
	if err != nil {
		return Config{}, err
	}
	return Config{Port: port, ShutdownTimeout: shutdownTimeout, FaultInjection: faultInjection, RatePerSecond: ratePerSecond}, nil
}

// boolFrom accepts only "true" or "false": a typo such as "ture" must stop the service, not silently disable
// (or enable) a feature.
func boolFrom(lookup func(string) (string, bool), key string, fallback bool) (bool, error) {
	raw, ok := lookup(key)
	switch {
	case !ok || raw == "":
		return fallback, nil
	case raw == "true":
		return true, nil
	case raw == "false":
		return false, nil
	default:
		return false, fmt.Errorf("%s must be true or false, got %q", key, raw)
	}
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

func positiveIntFrom(lookup func(string) (string, bool), key string, fallback int) (int, error) {
	raw, ok := lookup(key)
	if !ok || raw == "" {
		return fallback, nil
	}
	value, err := strconv.Atoi(raw)
	if err != nil || value <= 0 {
		return 0, fmt.Errorf("%s must be a positive integer, got %q", key, raw)
	}
	return value, nil
}
