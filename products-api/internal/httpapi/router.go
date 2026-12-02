// Package httpapi is the HTTP transport of products-api. It knows nothing about how products are stored.
package httpapi

import (
	"encoding/json"
	"log/slog"
	"net/http"
)

// HealthPath is the liveness endpoint shared by every service of the platform.
const HealthPath = "/health"

type healthResponse struct {
	Status string `json:"status"`
}

// NewRouter wires every route of the service on the Go 1.22+ ServeMux (method-aware patterns).
func NewRouter(logger *slog.Logger) http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET "+HealthPath, healthHandler(logger))
	return mux
}

func healthHandler(logger *slog.Logger) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		if err := json.NewEncoder(w).Encode(healthResponse{Status: "UP"}); err != nil {
			logger.ErrorContext(r.Context(), "health response not written", slog.String("error", err.Error()))
		}
	}
}
