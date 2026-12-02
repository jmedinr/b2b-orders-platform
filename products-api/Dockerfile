
# ---- build ----
FROM golang:1.27.4-alpine AS build
WORKDIR /src

# Dependencies first: this layer is cached while go.mod/go.sum do not change (go.sum appears with the first dependency).
COPY go.mod go.sum* ./
RUN go mod download

# Only the source tree: nothing else from the build context (stray .env files, keys) can reach a layer.
COPY cmd ./cmd
COPY internal ./internal
# Static binary (no libc) so it runs on distroless; -trimpath and stripped symbols for a small, reproducible image.
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/products-api ./cmd/products-api

# ---- runtime ----
# Distroless: no shell, no package manager, runs as an unprivileged user (uid 65532).
FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /out/products-api /products-api
USER nonroot:nonroot
EXPOSE 8081
ENTRYPOINT ["/products-api"]
