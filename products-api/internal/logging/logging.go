// Package logging builds the JSON logger that follows the platform log schema:
// {"timestamp": RFC 3339 UTC, "level": "INFO|WARN|ERROR|DEBUG", "service": "...", "message": "...", ...}.
package logging

import (
	"io"
	"log/slog"
)

const (
	timestampKey = "timestamp"
	messageKey   = "message"
	serviceKey   = "service"
)

// New returns a JSON logger writing to w with the platform field names and the service name on every line.
func New(w io.Writer, service string) *slog.Logger {
	handler := slog.NewJSONHandler(w, &slog.HandlerOptions{ReplaceAttr: renameStandardKeys})
	return slog.New(handler).With(slog.String(serviceKey, service))
}

func renameStandardKeys(groups []string, attr slog.Attr) slog.Attr {
	if len(groups) > 0 {
		return attr
	}
	switch attr.Key {
	case slog.TimeKey:
		attr.Key = timestampKey
		attr.Value = slog.StringValue(attr.Value.Time().UTC().Format("2006-01-02T15:04:05.000Z07:00"))
	case slog.MessageKey:
		attr.Key = messageKey
	}
	return attr
}
