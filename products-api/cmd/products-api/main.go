// Command products-api serves the product catalogue over HTTP.
//
// Usage:
//
//	products-api              start the server
//	products-api healthcheck  probe the local /health endpoint (used by the container healthcheck,
//	                          because the distroless runtime image has no shell, curl or wget)
package main

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"syscall"
	"time"

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/httpapi"
)

const (
	serviceName = "products-api"

	defaultPort            = 8081
	defaultShutdownTimeout = 10 * time.Second

	readHeaderTimeout  = 2 * time.Second
	readTimeout        = 5 * time.Second
	writeTimeout       = 10 * time.Second
	idleTimeout        = 60 * time.Second
	healthcheckTimeout = 2 * time.Second

	healthcheckCommand = "healthcheck"
)

type config struct {
	port            int
	shutdownTimeout time.Duration
}

func main() {
	cfg, err := loadConfig()
	if err != nil {
		fmt.Fprintln(os.Stderr, "invalid configuration:", err)
		os.Exit(1)
	}

	if len(os.Args) > 1 && os.Args[1] == healthcheckCommand {
		os.Exit(runHealthcheck(cfg.port))
	}

	logger := slog.New(slog.NewJSONHandler(os.Stdout, nil)).With(slog.String("service", serviceName))
	if err := run(cfg, logger); err != nil {
		logger.Error("server stopped with error", slog.String("error", err.Error()))
		os.Exit(1)
	}
}

func run(cfg config, logger *slog.Logger) error {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	server := &http.Server{
		Addr:              ":" + strconv.Itoa(cfg.port),
		Handler:           httpapi.NewRouter(logger),
		ReadHeaderTimeout: readHeaderTimeout,
		ReadTimeout:       readTimeout,
		WriteTimeout:      writeTimeout,
		IdleTimeout:       idleTimeout,
		// No BaseContext tied to the shutdown signal: in-flight requests must finish while draining,
		// not be cancelled the moment SIGTERM arrives.
	}

	serverErr := make(chan error, 1)
	go func() {
		logger.Info("server started", slog.Int("port", cfg.port))
		serverErr <- server.ListenAndServe()
	}()

	select {
	case err := <-serverErr:
		if !errors.Is(err, http.ErrServerClosed) {
			return fmt.Errorf("listen: %w", err)
		}
		return nil
	case <-ctx.Done():
		logger.Info("shutdown signal received, draining connections",
			slog.String("timeout", cfg.shutdownTimeout.String()))
	}

	shutdownCtx, cancel := context.WithTimeout(context.Background(), cfg.shutdownTimeout)
	defer cancel()
	if err := server.Shutdown(shutdownCtx); err != nil {
		return fmt.Errorf("graceful shutdown: %w", err)
	}
	logger.Info("server stopped")
	return nil
}

func runHealthcheck(port int) int {
	client := &http.Client{Timeout: healthcheckTimeout}
	resp, err := client.Get(fmt.Sprintf("http://127.0.0.1:%d%s", port, httpapi.HealthPath))
	if err != nil {
		fmt.Fprintln(os.Stderr, "healthcheck failed:", err)
		return 1
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		fmt.Fprintln(os.Stderr, "healthcheck failed: status", resp.StatusCode)
		return 1
	}
	return 0
}

func loadConfig() (config, error) {
	port, err := intFromEnv("PORT", defaultPort)
	if err != nil {
		return config{}, err
	}
	shutdownTimeout, err := durationFromEnv("SHUTDOWN_TIMEOUT", defaultShutdownTimeout)
	if err != nil {
		return config{}, err
	}
	return config{port: port, shutdownTimeout: shutdownTimeout}, nil
}

func intFromEnv(key string, fallback int) (int, error) {
	raw, ok := os.LookupEnv(key)
	if !ok || raw == "" {
		return fallback, nil
	}
	value, err := strconv.Atoi(raw)
	if err != nil || value <= 0 {
		return 0, fmt.Errorf("%s must be a positive integer, got %q", key, raw)
	}
	return value, nil
}

func durationFromEnv(key string, fallback time.Duration) (time.Duration, error) {
	raw, ok := os.LookupEnv(key)
	if !ok || raw == "" {
		return fallback, nil
	}
	value, err := time.ParseDuration(raw)
	if err != nil || value <= 0 {
		return 0, fmt.Errorf("%s must be a positive duration (e.g. 10s), got %q", key, raw)
	}
	return value, nil
}
