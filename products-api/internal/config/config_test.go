package config

import (
	"testing"
	"time"
)

func lookupFrom(env map[string]string) func(string) (string, bool) {
	return func(key string) (string, bool) {
		value, ok := env[key]
		return value, ok
	}
}

func TestLoadDefaults(t *testing.T) {
	cfg, err := Load(lookupFrom(nil))
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if cfg.Port != 8081 || cfg.ShutdownTimeout != 10*time.Second || cfg.FaultInjection {
		t.Fatalf("defaults = %+v, want port 8081, 10s and fault injection off", cfg)
	}
}

func TestLoadFromEnvironment(t *testing.T) {
	cfg, err := Load(lookupFrom(map[string]string{"PORT": "9000", "SHUTDOWN_TIMEOUT": "3s", "FAULT_INJECTION_ENABLED": "true"}))
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if cfg.Port != 9000 || cfg.ShutdownTimeout != 3*time.Second || !cfg.FaultInjection {
		t.Fatalf("config = %+v, want port 9000, 3s and fault injection on", cfg)
	}
}

func TestLoadRejectsInvalidValues(t *testing.T) {
	cases := map[string]map[string]string{
		"port not a number":       {"PORT": "abc"},
		"port zero":               {"PORT": "0"},
		"port negative":           {"PORT": "-1"},
		"port above 65535":        {"PORT": "70000"},
		"shutdown not a duration": {"SHUTDOWN_TIMEOUT": "ten"},
		"shutdown without unit":   {"SHUTDOWN_TIMEOUT": "10"},
		"shutdown zero":           {"SHUTDOWN_TIMEOUT": "0s"},
		"shutdown negative":       {"SHUTDOWN_TIMEOUT": "-5s"},
		"fault injection typo":    {"FAULT_INJECTION_ENABLED": "ture"},
		"rate limit zero":         {"RATE_LIMIT_PER_SECOND": "0"},
		"rate limit not a number": {"RATE_LIMIT_PER_SECOND": "fast"},
		"fault injection as 1":    {"FAULT_INJECTION_ENABLED": "1"},
	}
	for name, env := range cases {
		t.Run(name, func(t *testing.T) {
			if _, err := Load(lookupFrom(env)); err == nil {
				t.Fatalf("expected an error for %v", env)
			}
		})
	}
}

func TestLoadReadsRateLimitAndExplicitFalse(t *testing.T) {
	cfg, err := Load(lookupFrom(map[string]string{"RATE_LIMIT_PER_SECOND": "50", "FAULT_INJECTION_ENABLED": "false"}))
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if cfg.RatePerSecond != 50 || cfg.FaultInjection {
		t.Fatalf("config = %+v, want rate 50 and fault injection off", cfg)
	}
}
