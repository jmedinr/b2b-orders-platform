# Changelog

Platform versioning follows SemVer. Services and contracts are versioned independently (README, "Versionado").

## 1.0.0

- Phase 0, contracts: OpenAPI for products-api and clients-api, JSON Schemas for `orders.created.v1` and `orders.processed.v1`.
- Phase 0.5, walking skeleton: Docker Compose stack with health-gated startup and a non-functional smoke test.
- Phase 1, satellite services: products-api (Go) and clients-api (NestJS), with fault injection for QA.
- Phases 2-3, order-processor (Java): idempotent order processing, Kafka consumption and publication, MongoDB persistence, DLT.
- Delivery: `./run.sh` for local dev, staging (testing) and production (deliverable); CI on GitHub-hosted runners; QA end-to-end regression suite in `e2e/` (Playwright: APIs and the order flow over Kafka) and an optional load test (`./run.sh load`, docs/load-test.md).
