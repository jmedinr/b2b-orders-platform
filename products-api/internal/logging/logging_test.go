package logging

import (
	"bytes"
	"encoding/json"
	"log/slog"
	"testing"
	"time"
)

func TestLogLineFollowsPlatformSchema(t *testing.T) {
	var out bytes.Buffer
	New(&out, "products-api").Info("server started")

	var line map[string]any
	if err := json.Unmarshal(out.Bytes(), &line); err != nil {
		t.Fatalf("log line is not JSON: %v (%s)", err, out.String())
	}
	want := map[string]any{"level": "INFO", "service": "products-api", "message": "server started"}
	for key, value := range want {
		if line[key] != value {
			t.Errorf("%s = %v, want %v", key, line[key], value)
		}
	}
	timestamp, ok := line["timestamp"].(string)
	if !ok {
		t.Fatalf("timestamp missing or not a string: %v", line["timestamp"])
	}
	if _, err := time.Parse(time.RFC3339, timestamp); err != nil {
		t.Errorf("timestamp %q is not RFC 3339: %v", timestamp, err)
	}
	for _, legacy := range []string{"time", "msg"} {
		if _, present := line[legacy]; present {
			t.Errorf("legacy key %q must be renamed", legacy)
		}
	}
}

func TestOnlyTopLevelKeysAreRenamed(t *testing.T) {
	var out bytes.Buffer
	New(&out, "products-api").Info("hello", slog.Group("ctx", slog.String("msg", "kept"), slog.String("time", "kept")))

	var line map[string]any
	if err := json.Unmarshal(out.Bytes(), &line); err != nil {
		t.Fatalf("log line is not JSON: %v", err)
	}
	ctx, _ := line["ctx"].(map[string]any)
	if ctx["msg"] != "kept" || ctx["time"] != "kept" {
		t.Fatalf("grouped keys must stay untouched, got %v", line["ctx"])
	}
}
