# Requisitos, casos de uso y modelo de amenazas

Traduce el enunciado y la [propuesta de arquitectura](architecture-proposal.md) en requisitos verificables. Cada fila
tiene un identificador estable, la prueba o el artefacto que lo demuestra y su estado **medido contra el código**.

**Leyenda de estado:** ✅ implementado y cubierto por la prueba citada · 🟡 parcial o pendiente (se dice qué falta) ·
⚪ riesgo aceptado o fuera de alcance, con motivo.

**Alcance:** *Obl.* obligatorio del enunciado · *Opc.* opcional (PDF §18) · *Prod.* exigible solo antes de producción real.

## 1. Actores y activos

| Actor | Interacción |
|---|---|
| Productor de pedidos (externo) | Publica en `orders.created.v1` |
| `order-processor` | Consume, valida, consulta APIs, decide, persiste y publica |
| `products-api`, `clients-api` | Consultas internas de `order-processor` |
| Consumidores aguas abajo, operador | Leen `orders.processed.v1` y la DLT; diagnostican y reenvían |
| Desarrollador y CI | Cambian código y contratos; CI construye, prueba y escanea |

Activos: el resultado del pedido (estado e importes), los datos del cliente y del catálogo que determinan precio y
elegibilidad, los eventos y offsets de Kafka, los contratos y las imágenes desplegadas.

## 2. Requisitos funcionales

| ID | Requisito | Alc. | Prueba / evidencia | Estado |
|---|---|---|---|---|
| RF-01 | Consumir `orders.created.v1` con clave `orderId` | Obl. | `OrderProcessingE2EIT` | ✅ |
| RF-02 | Validar el contrato de entrada (obligatorios, `items` 1–100, `productId` único, cantidades, importes, mercado, moneda, identificadores, clave = `orderId`) | Obl. | `OrderValidatorTest`, `OrderCreatedParserTest`, `OrderCreatedListener` | ✅ |
| RF-03 | Un mensaje inválido no se persiste; va a la DLT `VALIDATION_ERROR` con el *payload* original | Obl. | `KafkaAdaptersIT`, E2E de evento inválido | ✅ |
| RF-04 | Consultar el cliente en `clients-api` y mapear la respuesta | Obl. | WireMock en `HttpEnrichmentAdapterTest` | ✅ |
| RF-05 | Consultar cada producto por mercado; la URL codifica `productId` y lleva `?market=` | Obl. | WireMock en `HttpEnrichmentAdapterTest` | ✅ |
| RF-06 | Elegibilidad con precedencia determinista (S17): cliente existe y `ACTIVE`, mismo mercado, productos existen, activos y en el mercado; si no, `REJECTED` con `totals = null` | Obl. | `EligibilityPolicyTest` (cada regla y combinaciones) | ✅ |
| RF-07 | Descuento del 3 % por línea para `WHOLESALE` con cantidad ≥ 20 | Obl. | `PricingTest` (19, 20, 21) | ✅ |
| RF-08 | Impuestos por mercado × categoría; 0 % con régimen `EXEMPT` | Obl. | `PricingTest` (matriz 3 × 3 y exención) | ✅ |
| RF-09 | `BigDecimal`, redondeo `HALF_UP` a 2 decimales por línea; totales sobre importes redondeados | Obl. | `PricingTest` y *golden test* con los datos del enunciado (1836.00 / 25.56 / 1810.44 / 289.67 / 2100.11) | ✅ |
| RF-10 | Persistir el resultado con los campos del PDF §8 y el Anexo A | Obl. | `MongoOrderRepositoryIT`, `OrderProcessingE2EIT` | ✅ |
| RF-11 | Publicar `orders.processed.v1` para `APPROVED` y `REJECTED`, válido contra su esquema | Obl. | `KafkaAdaptersIT`, `OrderProcessingE2EIT` | ✅ |
| RF-12 | DLT con el mensaje original y las cabeceras `x-*` del contrato | Obl. | `KafkaAdaptersIT`, `OrderFailuresE2EIT` | ✅ |
| RF-13 | Mismo `eventId`: sin segundo efecto; si sigue `PENDING`, se republica el mismo `eventId` de salida | Obl. | Concurrencia real con MongoDB; `OrderFailuresE2EIT` | ✅ |
| RF-14 | Mismo `orderId` y `eventVersion` con otro `eventId`: gana el primero; el otro va a la DLT `VERSION_CONFLICT` | Obl. | Concurrencia real; `OrderFailuresE2EIT` | ✅ |
| RF-15 | Versión menor tras una mayor: `STALE`, sin sobrescribir; dos versiones simultáneas se resuelven a favor de la mayor | Obl. | Inserción simultánea v1/v2 (20 repeticiones); `OrderFailuresE2EIT` | ✅ |
| RF-16 | Versión mayor: reemplazo completo y nuevo evento de salida | Obl. | Persistencia: `MongoOrderRepositoryIT`. E2E v1 → v2 con dos eventos: no escrito | 🟡 falta el E2E |
| RF-17 | `REJECTED` es terminal para su versión; `TECHNICAL_FAILURE` no lo es; un TF de una versión nueva no reemplaza un resultado publicado (`lastTechnicalFailure`) | Obl. | `OrderFailuresE2EIT` (TF de v2 con API caída, v1 conservado). Falta el E2E de *replay* de un TF hasta `APPROVED` | 🟡 |
| RF-18 | Error transitorio: 3 intentos con *backoff* y *jitter*; al agotarse, TF + DLT `EXTERNAL_TRANSIENT_EXHAUSTED` | Obl. | `verify(3)` en el adaptador HTTP; `OrderFailuresE2EIT` (503 agotado) | ✅ |
| RF-19 | Error definitivo (400, 401, 403, 404 sin `code`, cuerpo ilegible, enum desconocido): sin reintento; TF + DLT `EXTERNAL_DEFINITIVE_ERROR` | Obl. | `verify(1)` por caso; `OrderFailuresE2EIT` | ✅ |
| RF-20 | `Retry-After` en 429/503 acotado a 2 s; cuenta como intento | Obl. | Adaptador HTTP (`Retry-After: 10` recortado, 3 intentos) | ✅ |
| RF-21 | Error transitorio de persistencia o publicación: reintento sin límite con *backoff* (máx. 30 s), partición bloqueada, offset sin confirmar | Obl. | `KafkaAdaptersIT` (MongoDB lento, sin DLT). Falta el E2E con MongoDB caído | 🟡 |
| RF-22 | Error inesperado: 3 intentos → DLT `UNEXPECTED_ERROR` → commit | Obl. | `InfrastructureFailureTest`, `KafkaAdaptersIT` | ✅ |
| RF-23 | Respuesta parcial (un producto falla): todo el pedido queda en TF; nunca aprobación parcial | Obl. | Adaptador HTTP (un producto 503) y E2E | ✅ |
| RF-24 | `products-api`: `GET /products/{productId}?market=`, errores RFC 9457, ≥ 10 productos semilla en 3 mercados | Obl. | `service_test.go`, `router_test.go`, `contract_test.go` | ✅ |
| RF-25 | `clients-api`: `GET /clients/{clientId}`, errores RFC 9457, ≥ 6 clientes semilla en 3 mercados | Obl. | `clients.e2e-spec.ts`, `clients.service.spec.ts`, `problem-mapper.spec.ts` | ✅ |
| RF-26 | `GET /health` (*liveness*) en los tres servicios | Obl. | `health.e2e-spec.ts`, `HealthEndpointTest`, `smoke-test.sh` | ✅ |
| RF-27 | Simulación de fallos transitorios y definitivos, activable y desactivada por defecto | Obl. | `faults_test.go`, `faults.e2e-spec.ts`, `./run.sh e2e` | ✅ |
| RF-28 | `GET /orders/{orderId}` (solo lectura) | Opc. | `OrderProcessorApiContractTest` | ✅ |
| RF-29 | Aplicación Flutter para consultar pedidos | Opc. | Motivo y diseño previsto en el [README](../README.md#extensión-flutter-por-qué-no-y-cómo-se-haría) | ⚪ no implementada |

## 3. Requisitos no funcionales

| ID | Atributo | Requisito | Alc. | Evidencia | Estado |
|---|---|---|---|---|---|
| RNF-01 | Consistencia | Nunca un evento publicado sin pedido persistido; un solo efecto de negocio por pedido | Obl. | Persistir antes de publicar; escritura condicional; `OrderFailuresE2EIT` (reanudación `PENDING`) | ✅ |
| RNF-02 | Commit de offsets | `enable.auto.commit=false`, `AckMode.RECORD`; el offset se confirma tras persistir y publicar | Obl. | `WiringTest`, `KafkaAdaptersIT`. Falta el E2E de proceso muerto entre persistir y confirmar | 🟡 |
| RNF-03 | Rendimiento | Peor caso por registro × `max.poll.records=3` < `max.poll.interval.ms` (300 s) | Obl. | `WiringTest` (valores) y prueba de peor caso con WireMock | 🟡 falta el WireMock de peor caso |
| RNF-04 | Concurrencia | Paralelismo por particiones (3); máximo 8 llamadas simultáneas por pedido | Obl. | `ProductConcurrencyTest` (100 ítems) | ✅ |
| RNF-05 | Precisión | Ningún importe pasa por `double`; `Decimal128` en MongoDB | Obl. | `MongoOrderRepositoryIT`, tests de deserialización | ✅ |
| RNF-06 | Observabilidad | Logs JSON con esquema común; transiciones con `orderId`, `eventId`, `correlationId`, `partition` y `offset`; sin PII | Obl. | `LogSchemaTest`, `logging_test.go`, `service-json-logger.spec.ts`, `OrderProcessingE2EIT` | ✅ |
| RNF-07 | Métricas | Gauge `orders_publication_pending` y alerta; el resto de métricas del Anexo B | Obl. (gauge) / Opc. (resto) | `PublicationPendingMetrics`, `alerts.test.yml`. Parte del Anexo B sin implementar | ✅ gauge · 🟡 resto |
| RNF-08 | Mantenibilidad | El dominio no depende de Spring, Kafka, MongoDB ni HTTP | Obl. | `ArchitectureTest` (ArchUnit) | ✅ |
| RNF-09 | Compatibilidad | Sin cambios incompatibles no versionados; OpenAPI generada = commiteada | Obl. | Job `contracts` (`oasdiff` con canarios), `TestCommittedSpecMatchesTheCode`, `openapi-spec.spec.ts` | ✅ |
| RNF-10 | Operabilidad | Despliegue con un comando, smoke test y apagado con drenaje acotado | Obl. | `./run.sh staging`, `smoke-test.sh`, `SHUTDOWN_TIMEOUT` | ✅ |
| RNF-11 | Portabilidad | Todo en contenedores; build en Linux (CI) y Windows | Obl. | Verificado a mano en Windows (2026-12-02); CI en Linux | ✅ |
| RNF-12 | Calidad | Tests, lint y typecheck en verde en cada PR; revisión de código y de seguridad | Obl. | `ci.yml` sobre PR hacia `release` y `main`. Sin ruleset de rama mientras el repositorio sea privado | 🟡 |

## 4. Casos de uso

| ID | Flujo | Prueba |
|---|---|---|
| CU-01 Procesar pedido elegible | Evento válido → cliente y productos → elegible → cálculo → `PENDING` → publica → `PUBLISHED` | E2E del flujo por Kafka |
| CU-02 Rechazar pedido no elegible | Cliente inexistente, bloqueado o de otro mercado; producto inexistente, de otro mercado o descontinuado → `REJECTED` | E2E, un caso por regla |
| CU-03 Desviar mensaje inválido | JSON roto o contrato incumplido → DLT `VALIDATION_ERROR`; nada persistido | E2E |
| CU-04 Reentrega | El mismo `eventId`, una o dos veces | Concurrencia y E2E |
| CU-05 Revisión del pedido | `eventVersion` mayor → documento reemplazado y nuevo evento | Persistencia; E2E pendiente |
| CU-06 Dependencia caída | 429, 5xx, timeout o conexión rechazada → TF + DLT tras 3 intentos | Adaptador HTTP y E2E |
| CU-07 *Replay* desde la DLT | Reenvío manual tras corregir la causa | Pendiente (sin herramienta) |
| CU-08 Diagnosticar pedido ausente | Runbook del [Anexo B](architecture-proposal.md#anexo-b--observabilidad) y del [README](../README.md#investigar-un-pedido-que-no-aparece) | Manual |
| CU-09 Desplegar | PR en verde → staging (smoke + QA) → production | CI y `run.sh` |

## 5. Casos de abuso

| ID | Abuso | Defensa | Estado |
|---|---|---|---|
| CA-01 | Precio manipulado por el productor | Riesgo aceptado (T-02): el precio viene del evento | ⚪ |
| CA-02 | Números desmesurados (`quantity` 2³¹, `unitPrice` `1e999999999`, 40 dígitos) | RS-03a y RS-03b; `OrderCreatedParserTest` | ✅ |
| CA-03 | Reenvío de una versión antigua | Guarda de versión atómica (RS-12); E2E v2 → v1 | ✅ |
| CA-04 | Otro evento con la misma versión | `VERSION_CONFLICT`; concurrencia | ✅ |
| CA-05 / CA-06 | Inyección NoSQL, *path traversal* o SSRF por identificadores | RS-01, RS-02; patrón de identificadores; valores tipados en MongoDB | ✅ |
| CA-07 | Mensaje gigante, anidamiento, claves duplicadas | RS-03a, RS-20; tope de 256 KiB antes de parsear | ✅ |
| CA-10 | Inyección en logs (CRLF, escapes) | RS-06: JSON escapado; identificadores validados antes de entrar en el MDC | ✅ |
| CA-11 | Mensaje falso reprocesado desde la DLT | *Replay* revalidado (RS-01); herramienta de *replay* pendiente | 🟡 |
| CA-12 | `X-Correlation-Id` enorme o con control | Validación o regeneración de la cabecera (RS-06) | ✅ |
| CA-13 | Dependencia lenta que retiene al worker | RS-04, presupuesto de 10 s, semáforo de 8 | ✅ |
| CA-14 | Imagen o dependencia alterada | RS-11: versiones exactas, escaneo de CVE, excepción con fecha (ADR-006) | 🟡 *digests* pendientes |
| CA-15 | Secreto commiteado | RS-05: `gitleaks` en CI | ✅ |
| CA-17 | `eventVersion` inflada (2³¹−1) para bloquear revisiones | RS-03b (tope 2³¹−1, tipo `long`); la alerta por salto de versión no existe | 🟡 |
| CA-18 | *Replay* de un TF con *payload* alterado | T-28: hash del *payload* en el documento TF | 🟡 sin E2E |
| CA-19 | Cambio de segmento o régimen entre versiones | Política S9: se evalúa con los datos vigentes y el *snapshot* lo guarda | 🟡 sin E2E |
| CA-20 | Explotar el redondeo con líneas diminutas | RS-03b (escala ≤ 2) y tests de límites | 🟡 sin *property-based test* |
| CA-21 | Umbral de descuento y duplicados por mayúsculas | `PricingTest` (19/20/21); sensibilidad a mayúsculas documentada | ✅ |
| CA-22 | Campos extra en el evento | DTO cerrado; el evento crudo no se persiste | ✅ |
| CA-23 | Totales que desbordan `Decimal128` | RS-03b: topes de `quantity` y `unitPrice` | ✅ |
| CA-24 | `eventId` o `channel` con CRLF | Patrón de RS-03b; `OrderValidatorTest` | ✅ |

## 6. Requisitos de seguridad

Basados en OWASP ASVS 5.0, OWASP API Security Top 10 (2023) y OWASP Top 10 CI/CD Security Risks.

| ID | Requisito | Referencia | Estado |
|---|---|---|---|
| RS-01 | Validación estricta de entrada: tipos, rangos, listas cerradas y patrón `^[A-Za-z0-9_-]{1,64}$` para identificadores | ASVS V2 · CWE-20 | ✅ |
| RS-02 | Sin intérpretes alimentados por la entrada: consultas MongoDB con valores tipados; URLs con plantilla | ASVS V1 · CWE-943 · CWE-918 | ✅ |
| RS-03a | Límites del parser: mensaje ≤ 256 KiB (tópico y guarda previa al parseo, `PAYLOAD_TOO_LARGE`); anidamiento y longitud de números y cadenas acotados (`StreamReadConstraints`); precisión ≤ 18 y escala entre −9 y 18 comprobadas **antes** de operar; cabeceras HTTP ≤ 16 KiB | ASVS V2 · CWE-7 | ✅ |
| RS-03b | Topes de negocio, acordados con el dueño del contrato el 2026-12-02: escala de `unitPrice` ≤ 2 sobre el valor; `0 ≤ unitPrice ≤ 10⁹`; `1 ≤ quantity ≤ 1 000 000`; `1 ≤ eventVersion ≤ 2³¹−1`; patrón de `eventId` y `channel` | ASVS V2 · CWE-1284 | ✅ contrato y validador |
| RS-04 | Timeouts en todo el I/O: servidores, clientes HTTP, MongoDB, productor de Kafka | ASVS V13 · CWE-400 | ✅ (Tomcat: `connection-timeout` 5 s) |
| RS-05 | Sin secretos en el repositorio ni en las imágenes | ASVS V13 · CWE-798 | ✅ `.dockerignore` y `gitleaks` |
| RS-06 | Logs seguros: JSON escapado; sin nombres, identificación fiscal, cargas completas ni secretos; correlación validada | ASVS V16 · CWE-117 · CWE-532 | ✅ |
| RS-07 | Errores genéricos RFC 9457, sin *stack trace* ni causa; la DLT solo lleva la clase de excepción | ASVS V16 · CWE-209 | ✅ |
| RS-08 | Cabeceras de seguridad y ningún rastro del framework, en los tres servicios (`order-processor` añade `frame-ancestors 'none'` a su CSP) | ASVS V3 · API8:2023 | ✅ `clients-api`, `products-api`, `order-processor` |
| RS-09 | Mínimo privilegio en contenedores: no root, solo lectura, `cap_drop: ALL`, `no-new-privileges`, límites; excepciones justificadas (Kafka, MongoDB, `kafka-init`) | CIS Docker · CWE-250 | ✅ `scripts/check-container-policy.sh` (probado con una mutación) |
| RS-10 | Aislamiento de red: solo `order-processor` alcanza Kafka y MongoDB; red `data` `internal`; sin puertos de Kafka ni MongoDB en staging y production. Excepción: `qa-e2e` (perfil `qa`, nunca en production) | ASVS V13 · CWE-668 | ✅ `smoke-test.sh` comprueba que `apps` no alcanza Kafka ni MongoDB |
| RS-11 | Cadena de suministro: versiones exactas, `npm ci --ignore-scripts`, checksum de Maven y `-C`, escaneo (`osv-scanner`, `govulncheck`, `npm audit`) | ASVS V15 · OWASP A06/A08 | 🟡 *digests* de imagen pendientes; excepción con fecha en `osv-scanner.toml` y ADR-006 |
| RS-12 | Integridad de datos: escrituras condicionales, guarda de versión, `writeConcern: majority` | ASVS V15 · CWE-362 | ✅ |
| RS-13 | Trazabilidad: IDs y transiciones en logs; ubicación original y causa en la DLT. Auditoría de *replay* y despliegues | ASVS V16 · CWE-778 | 🟡 sin auditoría de *replay* (no hay herramienta) |
| RS-14 | Disponibilidad: semáforo por pedido y presupuesto de tiempo | API4:2023 | ✅ · 🟡 alertas de lag y de tasa de DLT no implementadas |
| RS-15 | Autenticación y cifrado entre componentes (SASL_SSL o mTLS, ACL, identidad de servicio) | ASVS V12, V13 · CWE-306 | ⚪ fuera del alcance local; pendiente en producción |
| RS-16 | Minimización de datos: sin identificación fiscal, contacto ni costos en contratos y eventos | ASVS V14 · API3:2023 | ✅ en contratos y eventos · 🟡 sin regla Spectral automatizada |
| RS-17 | Controles de seguridad en CI: SAST, SCA, secretos, análisis de workflows | OWASP SAMM | 🟡 SAST no incluido (Semgrep o CodeQL pendiente); SCA, secretos y workflows ✅ |
| RS-19 | Consumo seguro de APIs: cuerpo ≤ 64 KiB, `Content-Type` estricto, sin redirecciones, enum desconocido = error definitivo | API10:2023 | ✅ |
| RS-20 | Deserialización segura: DTO fijo sin `__TypeId__` ni tipos desde el cable; claves duplicadas y tokens sobrantes = `VALIDATION_ERROR`; la DLT descarta cabeceras entrantes `x-*`, `kafka_*` y `__*` | ASVS V1 · CWE-502 · CWE-436 | ✅ `KafkaAdaptersIT`, `OrderCreatedParserTest` |
| RS-21 | Rate limiting por instancia: `RATE_LIMIT_PER_SECOND` (200) con `429 RATE_LIMITED` y `Retry-After: 1` | API4:2023 · CWE-770 | ✅ `products-api` y `clients-api` (límite de instancia, no por cliente) |
| RS-22 | Sin datos de error internos: 5xx genérico en las tres APIs, `instance` escapado, valores rechazados no repetidos | CWE-209 | ✅ |
| RS-23 | Tamaños de Tomcat acotados: cabeceras 16 KiB, formularios 8 KiB, `max-swallow-size` 64 KiB, `max-connections` (en lugar de `threads.max`), cola 100 | CWE-400 · CWE-770 | ✅ |
| RS-24 | Endpoint interno sin autenticación: `GET /orders/{orderId}` expone el resultado a cualquiera con acceso a la red `apps` | API2:2023 · CWE-306 | ⚪ aceptado en local; pendiente en producción |
| RS-25 | Excepción RS-10 para `qa-e2e`: conecta a `data` para alcanzar Kafka y MongoDB (publicar y leer); solo perfil `qa`, solo el *test-runner*, bloqueado en production | CWE-668 | ⚪ aceptada, con controles en `check-container-policy.sh` |
| RS-26 | Excepción RS-10 para la Kafka UI de `docker-compose.tools.yml`: conecta a `data` solo para leer Kafka; herramienta local de dev y staging, modo solo lectura (`KAFKA_CLUSTERS_0_READONLY`), puerto en 127.0.0.1, bloqueada en production | CWE-668 | ⚪ aceptada, con controles en `check-container-policy.sh` |

## 7. Modelo de amenazas (STRIDE)

### 7.1 Límites de confianza

| Límite | Qué cruza | Riesgo principal |
|---|---|---|
| TB1 Productor → Kafka | Eventos de pedido | Entrada no confiable: manipulación, inyección, desbordamiento |
| TB2 `order-processor` → APIs | Consultas HTTP | Fallos, latencia, SSRF por identificador, respuestas maliciosas |
| TB3 Kafka → consumidores | Resultados | Duplicados (*at-least-once*); resultados falsos si otro puede escribir |
| TB4 Operador → DLT | *Replay* | Mensajes falsos o alterados, sin auditoría |
| TB5 Desarrollador → `run.sh` → Docker | Build y despliegue local | Quien ejecuta ya controla su Docker |
| TB6 Repositorio → CI | Workflows | PR con workflow malicioso; `GITHUB_TOKEN` de solo lectura y sin secretos |
| TB7 Host → puertos publicados | Kafka y MongoDB sin autenticación | Cualquier proceso del host lee o escribe; solo en desarrollo |

### 7.2 Riesgo

Probabilidad (P) e impacto (I) en B, M, A. Inherente = P × I sin mitigación; residual = con las mitigaciones
verificadas. Las mitigaciones no reducen el impacto: una amenaza de impacto A se mantiene en M o superior hasta tener
una prueba automatizada.

### 7.3 Matriz de amenazas

| ID | STRIDE | Amenaza | P | I | Mitigación | Verificación | Estado |
|---|---|---|---|---|---|---|---|
| T-01 | S | Un productor no autorizado publica pedidos | M | A | RS-15 en producción; en local, límite documentado | — | ⚪ local |
| T-02 | T | Precios manipulados por el productor | M | A | Riesgo aceptado (§8) y trazabilidad | — | ⚪ |
| T-03 | T | Cantidades, escalas o versiones desmesuradas | M | A | RS-03a, RS-03b | Tests en los límites | ✅ |
| T-04 | T | Inyección NoSQL, *path traversal* o SSRF | M | A | RS-01, RS-02 | Tests de adaptadores | ✅ |
| T-05 | D | *JSON bomb* o mensajes gigantes | M | M | RS-03a | `StreamReadConstraints`, tope del tópico | ✅ |
| T-06 | T | Reentrega o versión vieja sobrescriben el resultado | A | A | RS-12 | Concurrencia real y E2E | ✅ |
| T-07 | R | No poder explicar un resultado | M | M | Logs por transición, `reason` y *snapshot* | E2E | ✅ |
| T-08 | D | Dependencia lenta o caída retiene al worker | A | M | RS-04, RS-14, semáforo | WireMock con retrasos | ✅ |
| T-09 | D | Avalancha a la DLT durante una caída | M | M | Alerta por tasa de DLT no implementada | — | 🟡 |
| T-10 | S | Un contenedor se hace pasar por una API | B | A | RS-10 (redes); mTLS pendiente | Smoke test de aislamiento | 🟡 |
| T-11 | I | Trazas, cabeceras del framework o datos fiscales en respuestas | M | M | RS-07, RS-08, RS-16 | E2E de cabeceras y errores | ✅ |
| T-12 | D | *Slowloris*, cabeceras enormes | M | M | RS-03a, RS-04, RS-23 | Configuración | ✅ |
| T-13 | T / I | Acceso directo a MongoDB o Kafka desde un contenedor o el host | M | A | RS-10; puertos solo en desarrollo | Smoke test; configuración de CD | 🟡 credenciales pendientes |
| T-14 | T | Pérdida de una escritura confirmada en un *failover* | B | A | `writeConcern: majority` | Configuración; sin *failover* real (un nodo) | 🟡 |
| T-15 | I | La DLT expone datos comerciales a quien accede a Kafka | M | M | Retención de 14 días; sin puertos en CD | Configuración de tópicos | 🟡 sin ACL |
| T-16 | T | Mensaje falso inyectado y reprocesado | M | A | RS-01 en el *replay*; ACL pendiente | — | 🟡 sin *replay* |
| T-17 | T / I | Inyección en logs o PII | M | M | RS-06, RS-03b | Tests de formato | ✅ |
| T-18 | E | Escape desde un contenedor comprometido | B | A | RS-09 | `check-container-policy.sh`, `hadolint` | ✅ |
| T-19 | T | Imagen, paquete o distribución alterados | M | A | RS-11 | `osv-scanner`, `govulncheck`, `npm audit` | 🟡 *digests* |
| T-20 | I | Secretos commiteados | M | A | RS-05 | `gitleaks` | ✅ |
| T-21 | T | Cambio incompatible de contrato llega a producción | M | A | RNF-09 y CODEOWNERS | `oasdiff` con canarios | ✅ |
| T-22 | S / T | Un cliente con acceso a Kafka se une al grupo o mueve offsets | M | A | Sin puerto 9094 en CD; ACL de grupo pendiente | Smoke test de aislamiento | 🟡 |
| T-23 | S | Un tercero publica un `APPROVED` falso en `orders.processed.v1` | M | A | ACL de escritura pendiente | — | ⚪ local |
| T-24 | T / E | `__TypeId__` o cabeceras `x-*` falsas copiadas a la DLT | M | A | RS-20 | `KafkaAdaptersIT` | ✅ |
| T-25 | T | Claves JSON duplicadas que engañan al validador | M | A | RS-20 | `OrderCreatedParserTest` | ✅ |
| T-26 | D | `1e999999999` agota CPU o memoria y bloquea la partición | M | A | RS-03a (precisión y escala antes de operar) | Test de tiempo < 50 ms | ✅ |
| T-27 | D | Mensaje envenenado clasificado como transitorio bloquea la partición | B | A | Lista cerrada de excepciones transitorias; alerta de lag pendiente | Test de clasificación | 🟡 sin alerta de lag |
| T-28 | T / R | *Replay* de un TF con *payload* alterado | M | A | Hash del *payload* en el TF (distinto → `VERSION_CONFLICT`) | Pendiente: E2E de *replay* | 🟡 |
| T-29 | D / T | Timestamps del productor manipulados | B | M | `message.timestamp.type=LogAppendTime` | `create-topics.sh` | ✅ |
| T-30 | R | Logs rotados o evidencia perdida por una avalancha | M | M | Rotación 10 MB × 3; logs fuera del host no implementados | — | 🟡 |
| T-31 | I / D | Exposición de `env`, `heapdump` o métricas con IDs | M | M | Lista cerrada (`health` y `prometheus`); `/prometheus` en el mismo puerto | `HealthEndpointTest` | 🟡 puerto de gestión pendiente |
| T-32 | T | Un PR relaja la validación sin romper la compatibilidad | M | A | CODEOWNERS en `contracts/**` | Job `contracts` | 🟡 sin test de invariantes |
| T-35 | T / D | La simulación de fallos queda activa en production | B | A | Desactivada por defecto; `deploy.sh` la fuerza a `false` | `deploy.sh`, `./run.sh e2e` | ✅ |
| T-36 | T / E | Superficie de cadena de suministro de la suite QA | M | M | Versiones exactas, `npm ci --ignore-scripts`, perfil `qa` que `run.sh` niega en production y `deploy.sh` vacía (`COMPOSE_PROFILES=""`) y rechaza si `qa-e2e` aparece en el modelo base | `check-container-policy.sh` | ✅ |
| T-37 | T / I / E | Interfaz web local sin autenticación (Kafka UI) con acceso a la red `data` | B | M | RS-26: modo solo lectura y configuración dinámica desactivada, solo 127.0.0.1, `run.sh` la niega en production y `deploy.sh` no carga el archivo | `check-container-policy.sh` en CI | 🟡 sin autenticación; ataques desde el navegador (p. ej. DNS *rebinding*) quedan limitados a lectura |

### 7.4 Riesgos aceptados

| Riesgo | Motivo | Revisión |
|---|---|---|
| Sin autenticación ni TLS entre componentes en local (T-01, T-10, T-13, T-15, T-22, T-23, RS-15, RS-24) | Entorno de simulación con red segmentada | Antes de cualquier despliegue fuera de la máquina local |
| Precio unitario del productor sin contrastar (T-02, CA-01) | El enunciado no define una fuente de precios; `products-api` no expone precios | En la defensa; si negocio exige integridad, contrato de precios por mercado |
| El log del error 500 de `order-processor` incluye el mensaje y la traza de la excepción, que pueden repetir parte de la entrada (CWE-532 residual) | La respuesta HTTP es genérica; el log es interno y hace falta para diagnosticar. Los identificadores se validan antes de entrar en el MDC | Al enviar los logs fuera del host o si una excepción llega a incluir datos de cliente |
| Spring Boot 3.5 sin soporte de código abierto desde el 2026-06-30 | Restricción del enunciado ([ADR-006](adr/006-spring-webmvc-cve-exception.md)) | Al migrar a Spring Boot 4 |

## 8. Entregables del enunciado (PDF §15–16)

| Entregable | Evidencia | Estado |
|---|---|---|
| Los tres servicios, configuración externalizada | Código y [variables del README](../README.md#configuración) | ✅ |
| Índices e inicialización de MongoDB | `OrderIndexes` al arrancar; replica set en el healthcheck | ✅ |
| Datos semilla y simulación de fallos | RF-24, RF-25, RF-27 | ✅ |
| `docker-compose.yml` | Raíz del repositorio | ✅ |
| README: requisitos, ejecución, pruebas, evento de ejemplo, verificación, variables y limitaciones | [README](../README.md) | ✅ |
| Uso de herramientas de IA (PDF §16) | [Sección del README](../README.md#uso-de-herramientas-de-ia) | ✅ |
| Propuesta de arquitectura, liderazgo técnico y ADRs (≥ 2) | `docs/` | ✅ |
| Notas de implementación | [implementation-notes.md](implementation-notes.md) | ✅ |
| Historial de Git | Commits pequeños por cambio | ✅ |

## 9. Uso de este documento

1. Antes de un cambio, filtra las filas 🟡 del área afectada: son los criterios de aceptación.
2. En cada PR, enumera los identificadores que cubre (por ejemplo, `RF-06`, `RS-01`, `T-04`) y actualiza su estado.
3. En la revisión de seguridad, contrasta el diff con §6 y §7.3. Una amenaza nueva es una fila `T-xx`.
4. Las filas abiertas al entregar pasan a [implementation-notes.md](implementation-notes.md) (riesgos residuales y
   funcionalidades no terminadas).
