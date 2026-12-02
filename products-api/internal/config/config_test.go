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
	if cfg.Port != 8081 || cfg.ShutdownTimeout != 10*time.Second {
		t.Fatalf("defaults = %+v, want port 8081 and 10s", cfg)
	}
}

func TestLoadFromEnvironment(t *testing.T) {
	cfg, err := Load(lookupFrom(map[string]string{"PORT": "9000", "SHUTDOWN_TIMEOUT": "3s"}))
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if cfg.Port != 9000 || cfg.ShutdownTimeout != 3*time.Second {
		t.Fatalf("config = %+v, want port 9000 and 3s", cfg)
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
	}
	for name, env := range cases {
		t.Run(name, func(t *testing.T) {
			if _, err := Load(lookupFrom(env)); err == nil {
				t.Fatalf("expected an error for %v", env)
			}
		})
	}
}
