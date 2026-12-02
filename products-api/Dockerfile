# syntax=docker/dockerfile:1

# ---- build ----
FROM golang:1.24-alpine AS build
WORKDIR /src

# Dependencies first: this layer is cached while go.mod/go.sum do not change.
COPY go.mod ./
RUN go mod download

COPY . .
# Static binary (no libc) so it runs on distroless; -trimpath and stripped symbols for a small, reproducible image.
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/products-api ./cmd/products-api

# ---- runtime ----
# Distroless: no shell, no package manager, runs as an unprivileged user (uid 65532).
FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /out/products-api /products-api
USER nonroot:nonroot
EXPOSE 8081
ENTRYPOINT ["/products-api"]
