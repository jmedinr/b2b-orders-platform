// Command products-api serves the product catalogue over HTTP.
//
// Usage:
//
//	products-api              start the server
//	products-api openapi      print the OpenAPI specification generated from the code (ADR-003)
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

	"github.com/jmedinr/b2b-orders-platform/products-api/internal/config"
	"github.com/jmedinr/b2b-orders-platform/products-api/internal/httpapi"
	"github.com/jmedinr/b2b-orders-platform/products-api/internal/logging"
	"github.com/jmedinr/b2b-orders-platform/products-api/internal/product"
	"github.com/jmedinr/b2b-orders-platform/products-api/internal/storage/memory"
)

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

func main() {
	if len(os.Args) > 1 && os.Args[1] == openapiCommand {
		os.Exit(printOpenAPI())
	}

	logger := logging.New(os.Stdout, serviceName)

	cfg, err := config.FromEnv()
	if err != nil {
		logger.Error("invalid configuration", slog.String("error", err.Error()))
		os.Exit(1)
	}

	if len(os.Args) > 1 && os.Args[1] == healthcheckCommand {
		os.Exit(runHealthcheck(cfg.Port))
	}

	if err := run(cfg, logger); err != nil {
		logger.Error("server stopped with error", slog.String("error", err.Error()))
		os.Exit(1)
	}
}

func run(cfg config.Config, logger *slog.Logger) error {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	server := &http.Server{
		Addr:              ":" + strconv.Itoa(cfg.Port),
		Handler:           newHandler(cfg, logger),
		ReadHeaderTimeout: readHeaderTimeout,
		ReadTimeout:       readTimeout,
		WriteTimeout:      writeTimeout,
		IdleTimeout:       idleTimeout,
		MaxHeaderBytes:    maxHeaderBytes,
		// No BaseContext tied to the shutdown signal: in-flight requests must finish while draining,
		// not be cancelled the moment SIGTERM arrives.
	}

	serverErr := make(chan error, 1)
	go func() {
		logger.Info("server started", slog.String("version", version), slog.Int("port", cfg.Port))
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
			slog.String("timeout", cfg.ShutdownTimeout.String()))
	}

	shutdownCtx, cancel := context.WithTimeout(context.Background(), cfg.ShutdownTimeout)
	defer cancel()
	if err := server.Shutdown(shutdownCtx); err != nil {
		return fmt.Errorf("graceful shutdown: %w", err)
	}
	logger.Info("server stopped")
	return nil
}

func newHandler(cfg config.Config, logger *slog.Logger) http.Handler {
	opts := []httpapi.Option{httpapi.WithRateLimit(cfg.RatePerSecond)}
	if cfg.FaultInjection {
		logger.Warn("fault injection enabled: special product ids simulate failures (never in production)")
		opts = append(opts, httpapi.WithFaultInjection())
	}
	return httpapi.NewRouter(logger, product.NewService(memory.NewSeeded()), opts...)
}

// printOpenAPI writes the specification to stdout; it needs no configuration and starts no server.
func printOpenAPI() int {
	spec, err := httpapi.SpecYAML()
	if err != nil {
		fmt.Fprintln(os.Stderr, "openapi export failed:", err)
		return 1
	}
	if _, err := os.Stdout.Write(spec); err != nil {
		fmt.Fprintln(os.Stderr, "openapi export failed:", err)
		return 1
	}
	return 0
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
