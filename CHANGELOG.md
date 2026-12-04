# Changelog

Formato según [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/). Versionado de la plataforma según
[SemVer](https://semver.org/lang/es/). Los servicios y los contratos se versionan por separado
([README](README.md#versionado)).

## [Unreleased]

### Added

- `docker-compose.tools.yml` y `./run.sh tools up|down [dev|staging]`: Kafka UI (kafbat, solo lectura) y Prometheus locales
  (opcionales, nunca en production), con `infra/observability/prometheus.yml` y las reglas de `alerts.yml`.

## [1.0.0] - 2026-12-03

### Added

- `order-processor` (Java 21, Spring Boot 3.5): consumo de `orders.created.v1`, validación del contrato, elegibilidad,
  precios con `BigDecimal` y reglas de mercado, persistencia idempotente en MongoDB, publicación de
  `orders.processed.v1` y de `orders.processing.dlt`.
- `GET /orders/{orderId}` de solo lectura en `order-processor` (contrato `contracts/openapi/order-processor.yaml`).
- `products-api` (Go, Huma v2): `GET /products/{productId}?market=`, con datos semilla en MX, CO y PE.
- `clients-api` (NestJS 11): `GET /clients/{clientId}`, con datos semilla en los tres mercados.
- Simulación de fallos transitorios y definitivos en `products-api` y `clients-api`, desactivada por defecto
  (`FAULT_INJECTION_ENABLED`).
- Infraestructura de Compose: Kafka 4.3 (KRaft), MongoDB 8.0 en *replica set*, `kafka-init` con tópicos explícitos.
- Entornos `dev`, `staging` y `production` con `./run.sh`, *smoke test* de despliegue y `scripts/check-container-policy.sh`.
- Suite QA de regresión `e2e/` (Playwright Test, solo API) con informe HTML, y prueba de carga opcional
  (`./run.sh load`, [docs/load-test.md](docs/load-test.md)).
- Métricas de `order-processor` en `/prometheus`, incluida `orders_publication_pending`, y reglas de alerta
  versionadas con pruebas `promtool` ([infra/observability](infra/observability)).
- Contratos OpenAPI de las tres APIs, generados desde el código de `products-api` y `clients-api` y validados contra
  él; JSON Schemas de los dos eventos con ejemplos válidos e inválidos.
- CI en GitHub Actions: pruebas, cobertura ≥ 90 %, contratos (`oasdiff`), escaneo de dependencias, secretos y workflows.

### Changed

- Los tres servicios escriben logs JSON con el mismo esquema (`timestamp`, `level`, `service`, `message`).
- Cada servicio expone solo `GET /health` (*liveness*) y, en `order-processor`, `/prometheus`.

### Security

- Contenedores sin root, con sistema de archivos de solo lectura, `cap_drop: ALL`, `no-new-privileges` y límites de
  CPU, memoria y procesos.
- Kafka y MongoDB fuera de la red de las APIs y sin puertos publicados en staging y production.
- Errores RFC 9457 con mensajes genéricos; cabeceras de seguridad en los tres servicios; límites de cabeceras y
  de tamaño de petición en Tomcat.
- Límite de peticiones por instancia (`RATE_LIMIT_PER_SECOND`, 200 por defecto) en `products-api` y `clients-api`.
- Validación estricta de entrada: tamaño de mensaje, escala y topes numéricos (`unitPrice` ≤ 10⁹ con 2 decimales,
  `quantity` ≤ 1 000 000, `eventVersion` ≤ 2³¹−1) antes de operar.
- Dependencias de `order-processor` con versiones parcheadas de Tomcat, Jackson y Log4j2; una excepción con fecha de
  caducidad para `spring-webmvc` ([ADR-006](docs/adr/006-spring-webmvc-cve-exception.md)).

[1.0.0]: https://github.com/jmedinr/b2b-orders-platform/releases/tag/v1.0.0
