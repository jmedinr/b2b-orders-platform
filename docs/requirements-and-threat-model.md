# Requisitos, casos de uso y modelo de amenazas

Documento de diseño que traduce el enunciado y la [propuesta de arquitectura](architecture-proposal.md) en
requisitos **verificables**. Cada requisito, caso de abuso y amenaza tiene un identificador estable y apunta a la
prueba que lo demuestra. Así se sabe qué probar en cada fase y qué falta.

## 0. Leyenda

- **Identificadores:** `RF` funcional · `RNF` no funcional · `CU` caso de uso · `CA` caso de abuso ·
  `RS` requisito de seguridad · `T` amenaza (STRIDE) · `E` entregable.
- **Alcance:**
  - **Obl.** = obligatorio para entregar la prueba técnica.
  - **Opc.** = opcional del enunciado (PDF §18).
  - **Prod.** = exigible solo antes de un despliegue productivo; en local se acepta con motivo.
  - **Obl. (CD)** = obligatorio porque el equipo decidió tener CI en GitHub y una entrega local reproducible
    (staging → production con `run.sh`, [ADR-005](adr/005-simplified-local-delivery.md)). El enunciado no exige
    CD. Las filas que solo aplicaban al runner propio del diseño anterior (ADR-004) quedan como ⚪ *retirado*.
- **Fase** (alineadas con la propuesta §12):
  - 0 = diseño y contratos;
  - 0.5 = esqueleto desplegable (*walking skeleton*, ver [notas](implementation-notes.md));
  - 1 = servicios satélite;
  - 2 = dominio de `order-processor`;
  - 3 = adaptadores y *slice* vertical;
  - 4 = robustez, E2E de fallos y cierre;
  - CI = pipeline de CI/CD;
  - 5 = opcionales.
- **Estado:**
  - ✅ implementado **y** verificado por la prueba citada;
  - 🟡 pendiente (planificado en la fase indicada); un estado mixto ("✅ X / 🟡 Y") cuenta como 🟡;
  - ⚪ riesgo aceptado o fuera de alcance, con motivo.
- **Mantenimiento:**
  - Cada PR que implemente o cambie un requisito actualiza su fila: estado y nombre real de la prueba.
  - La revisión de seguridad de cada PR contrasta el diff con §7. Una amenaza nueva se añade como fila `T-xx`,
    no como comentario suelto.

---

## 1. Alcance, actores y activos

| Actor | Tipo | Interacción |
|---|---|---|
| Productor de pedidos | Sistema externo (fuera de alcance) | Publica en `orders.created.v1` |
| `order-processor` | Servicio propio | Consume, enriquece, decide, persiste, publica |
| `products-api`, `clients-api` | Servicios propios | Responden consultas de `order-processor` |
| Consumidores aguas abajo | Sistemas externos | Leen `orders.processed.v1` |
| Operador / soporte | Persona | Diagnostica, hace *replay* desde la DLT, opera Kafka |
| Desarrollador | Persona | Cambia código, contratos y workflows; hace push de ramas |
| GitHub Actions (runners alojados) | Sistema | Construye, prueba y escanea cada PR; no despliega ni usa secretos |
| `run.sh` | Sistema | Construye y despliega staging y production en el Docker local de quien lo ejecuta |

| Activo | Por qué importa |
|---|---|
| Resultado del pedido (estado, importes) | Efecto de negocio y contable; debe ser único y correcto |
| Datos del cliente (segmento, régimen fiscal) | Determinan descuentos e impuestos; información comercial |
| Catálogo (estado, categoría fiscal) | Determina elegibilidad e impuestos |
| Eventos y offsets de Kafka (entrada, salida, DLT, *consumer group*) | Fuente y salida del proceso; un offset movido salta o repite pedidos |
| Contratos (OpenAPI, JSON Schema) | Romperlos o relajarlos rompe la integración o la validación |
| Imágenes, pipeline y host Docker | Lo que se despliega es lo que corre; el socket de Docker equivale a root en el host |

---

## 2. Requisitos funcionales

| ID | Requisito | Origen | Alc. | Fase | Prueba que lo demuestra | Estado |
|---|---|---|---|---|---|---|
| RF-01 | Consumir `orders.created.v1` con clave `orderId` | PDF §3, §5 | Obl. | 3 | E2E Testcontainers: evento publicado → resultado persistido | ✅ `OrderProcessingE2EIT` |
| RF-02 | Validar el contrato de entrada: obligatorios, `items` 1–100, `productId` único, `quantity` entero > 0, `unitPrice` ≥ 0, mercado MX/CO/PE, moneda acorde, `eventVersion` ≥ 1, clave = `orderId` si no es nula, identificadores con patrón | PDF §5; propuesta S2, S5, S18, S19 | Obl. | 2 | Unitarias del validador: un caso por regla y por límite | 🟡 validador ✅ (`OrderValidatorTest`); clave = `orderId` pendiente en F3 (Kafka) |
| RF-03 | Un mensaje inválido no se persiste como pedido; va a la DLT `VALIDATION_ERROR` con el *payload* original | PDF §5, §11 | Obl. | 3 | E2E: inválido → DLT y ningún documento en MongoDB | 🟡 |
| RF-04 | Consultar el cliente en `clients-api` y mapear la respuesta | PDF §3 | Obl. | 3 | WireMock: 200 → modelo de dominio; 404 con `CLIENT_NOT_FOUND` → no encontrado; `X-Correlation-Id` enviado | 🟡 |
| RF-05 | Consultar cada producto en `products-api` por mercado | PDF §3 | Obl. | 3 | WireMock: 200 → modelo; 404 con `PRODUCT_NOT_FOUND` o `PRODUCT_NOT_AVAILABLE_IN_MARKET`; la URL codifica `productId` y lleva `?market=` | 🟡 |
| RF-06 | Elegibilidad: cliente existe y `ACTIVE`, mismo mercado, productos existen y `ACTIVE`; si no, `REJECTED` con razón y precedencia determinista (S17) y `totals = null` | PDF §7 | Obl. | 2 | Unitarias de `EligibilityPolicy`: cada regla y combinaciones de reglas para la precedencia | ✅ `EligibilityPolicyTest` |
| RF-07 | Descuento del 3 % por línea para `WHOLESALE` con cantidad ≥ 20 | PDF §7 | Obl. | 2 | Unitarias en el umbral (19, 20, 21) y por segmento | ✅ `PricingTest` |
| RF-08 | Impuestos por mercado × categoría; 0 % si el régimen es `EXEMPT` | PDF §7 | Obl. | 2 | Unitaria parametrizada de la matriz 3 × 3, más la exención | ✅ `PricingTest` |
| RF-09 | Cálculo por línea con `BigDecimal` y `HALF_UP` a 2 decimales; los totales suman importes ya redondeados | PDF §7 | Obl. | 2 | Unitarias de redondeo + *golden test* con los datos semilla S16 (1836.00 / 25.56 / 1810.44 / 289.67 / 2100.11) | ✅ `PricingTest` (golden S16) |
| RF-10 | Persistir el resultado con los campos del PDF §8 y el Anexo A de la propuesta | PDF §8 | Obl. | 3 | Testcontainers: `eventId`, `eventVersion`, `status`, *snapshot* del cliente, líneas, totales en `Decimal128`, `reason`, `receivedAt`, `processedAt`, `trace`, `schemaVersion` | 🟡 ✅ persistencia (`MongoOrderRepositoryIT`) y E2E (`OrderProcessingE2EIT`): documento del Anexo A con `occurredAt`, `Decimal128`, `schemaVersion` y `trace`; `trace.externalAttempts` diferido (ver notas) |
| RF-11 | Publicar `orders.processed.v1` para `APPROVED` y `REJECTED` | PDF §9 | Obl. | 3 | E2E: evento en el tópico de salida, válido contra su esquema | ✅ E2E (`OrderProcessingE2EIT`): evento en el tópico de salida con las cifras del ejemplo (1836.00 / 25.56 / 1810.44 / 289.67 / 2100.11); publicador y formato en `KafkaAdaptersIT` |
| RF-12 | Enviar a `orders.processing.dlt` con el mensaje original y la metadata del contrato | PDF §11 | Obl. | 3 | E2E: cabeceras `x-*` conforme a `contracts/README.md` | ✅ `KafkaAdaptersIT` y `OrderFailuresE2EIT` (bytes originales, clave, las once cabeceras `x-*` del contrato) |
| RF-13 | Mismo `eventId` repetido: sin segundo efecto de negocio; si el documento sigue `PENDING`, se republica el **mismo** `eventId` de salida | PDF §10 caso 1 | Obl. | 3 / 4 | F3: concurrencia real con 2 hilos contra MongoDB. F4: E2E de duplicado, incluida la republicación | ✅ F3: concurrencia real con 2 hilos (`MongoOrderRepositoryIT`). F4: `OrderFailuresE2EIT` (duplicado sin segundo resultado; reanudación `PENDING` republica el mismo `eventId` sin llamar a las APIs) |
| RF-14 | Mismo `orderId` y `eventVersion` con distinto `eventId`: el primero gana; el segundo va a la DLT `VERSION_CONFLICT` | PDF §10 caso 2 | Obl. | 3 / 4 | F3: concurrencia real. F4: E2E | ✅ F3: concurrencia real. F4: `OrderFailuresE2EIT` (DLT `VERSION_CONFLICT`, el documento conserva el primero) |
| RF-15 | Una versión menor tras una mayor se descarta sin sobrescribir; dos versiones insertadas a la vez se resuelven a favor de la mayor | PDF §10 caso 3 | Obl. | 3 / 4 | F3: inserción simultánea v1/v2. F4: E2E v2 → v1 | ✅ F3: inserción simultánea v1/v2 (20 repeticiones). F4: `OrderFailuresE2EIT` (v2 → v1: sin resultado ni DLT, documento en v2) |
| RF-16 | Una versión mayor reemplaza el resultado completo (sin campos residuales) y emite un nuevo evento de salida | Propuesta S3, §6 | Obl. | 3 / 4 | E2E v1 → v2: documento reemplazado y dos eventos de salida | 🟡 persistencia ✅ (reemplazo completo, sin residuos); falta el E2E v1 → v2 con dos eventos de salida (no escrito en F4: el reemplazo lo cubre `MongoOrderRepositoryIT`) |
| RF-17 | `REJECTED` es terminal para su versión; `TECHNICAL_FAILURE` no lo es (el mismo evento puede reprocesarse). Un TF de una versión nueva no reemplaza un resultado ya publicado (`lastTechnicalFailure`) | Propuesta S10, S11, §6 | Obl. | 3 / 4 | E2E: *replay* de un TF → `APPROVED`; v1 `APPROVED` → v2 TF → el documento conserva v1 | 🟡 persistencia ✅; `OrderFailuresE2EIT`: v1 `APPROVED` → v2 con API caída: el documento conserva v1 y anota `lastTechnicalFailure` ✅. Falta el E2E de *replay* de un TF → `APPROVED` |
| RF-18 | Error externo **transitorio** (429, 500, 502, 503, 504, timeout, conexión rechazada): 3 intentos con *backoff* y *jitter*; al agotarse, `TECHNICAL_FAILURE` + DLT `EXTERNAL_TRANSIENT_EXHAUSTED` | PDF §11 | Obl. | 3 | WireMock: `verify(3, …)`, tiempos entre intentos, estado y DLT | ✅ adaptador HTTP (`verify(3)`, 429/5xx/timeout/conexión rechazada) y `OrderFailuresE2EIT` (503 agotado → TF persistido, sin evento de salida, DLT `EXTERNAL_TRANSIENT_EXHAUSTED`) |
| RF-19 | Error externo **definitivo** (400, 401, 403, 404 sin `code` del contrato, cuerpo ilegible, enum desconocido): sin reintento; `TECHNICAL_FAILURE` + DLT `EXTERNAL_DEFINITIVE_ERROR` | PDF §11; propuesta §5 | Obl. | 3 | WireMock: `verify(1, …)` por cada caso, estado y DLT | ✅ adaptador HTTP (`verify(1)` por caso) y `OrderFailuresE2EIT` (400 → una sola llamada, TF, DLT `EXTERNAL_DEFINITIVE_ERROR`) |
| RF-20 | `Retry-After` en 429/503: se espera como máximo 2 s y el intento cuenta | Propuesta §5 | Obl. | 3 | WireMock con `Retry-After: 10`: espera ≤ 2 s y 3 intentos en total | 🟡 adaptador HTTP ✅ (`Retry-After: 10` recortado, 3 intentos); falta el cap de 2 s con los valores reales en E2E |
| RF-21 | Error de **persistencia o publicación transitorio**: excepción, reintento sin límite con *backoff* (máx. 30 s), partición bloqueada, offset sin confirmar; al recuperarse, `PENDING` → `PUBLISHED` | PDF §11; ADR-002 | Obl. | 4 | E2E con MongoDB detenido y con Kafka sin confirmar: nada se pierde y se recupera solo | 🟡 política ✅ (`KafkaAdaptersIT`: MongoDB lento 5 veces → reintento sin DLT y sin commit hasta recuperarse); E2E con MongoDB caído en F4 |
| RF-22 | Error **inesperado** o de infraestructura permanente: 3 intentos → DLT `UNEXPECTED_ERROR` → commit | Propuesta §6 | Obl. | 3 | Test de clasificación del *error handler* con excepciones de cada tipo | 🟡 ✅ `InfrastructureFailureTest` (clasificación) y `KafkaAdaptersIT` (3 intentos → DLT `UNEXPECTED_ERROR` → commit, la partición sigue) |
| RF-23 | Respuesta parcial (cliente OK y un producto falla): todo el pedido queda en `TECHNICAL_FAILURE`; nunca aprobación parcial | PDF §11 | Obl. | 3 | WireMock: un producto 503 y los demás 200 → TF | 🟡 adaptador HTTP ✅ (un producto 503 → fallo de todo el pedido); persistencia y DLT en F3.2/3 |
| RF-24 | `products-api`: `GET /products/{productId}?market=`, validación, errores RFC 9457, ≥ 10 productos semilla en 3 mercados, transporte separado de la consulta, `context.Context` propagado hasta el repositorio | PDF §6 | Obl. | 1 | `service_test.go` (incluye `TestGetWithCancelledContextDoesNotReachRepository`), `repository_test.go` (semilla: 12 productos, 3 mercados, 3 categorías, S16), `router_test.go` (200, 400, ambos 404 de negocio, 500 sin filtrar la causa, 503, *panic*, correlación) y `contract_test.go` (errores contra `common/problem.yaml`) | ✅ |
| RF-25 | `clients-api`: `GET /clients/{clientId}`, validación explícita, errores RFC 9457, ≥ 6 clientes semilla en 3 mercados, controller, servicio y repositorio separados | PDF §6 | Obl. | 1 | Unitarias Jest del servicio y del repositorio; Supertest del endpoint. ✅ `clients.e2e-spec.ts` (200, 400 sin valores repetidos, 404 de negocio frente a ruta equivocada, 500 genérico), `clients.service.spec.ts`, `problem-mapper.spec.ts` | ✅ |
| RF-26 | `GET /health` (*liveness*) en los tres servicios | PDF §6 | Obl. | 0.5 | `TestHealthReturnsUp`, `health.e2e-spec.ts`, `HealthEndpointTest` + `scripts/smoke-test.sh` | ✅ |
| RF-27 | Simulación de fallos transitorios **y** definitivos activable por configuración (desactivada por defecto) | PDF §15 | Obl. | 1 | Por cada ID de fallo: respuesta con el flag activado y comportamiento normal con el flag desactivado. ✅ `products-api`: `faults_test.go` (4 IDs, desactivado por defecto, `PRD-SLOW` se detiene si el cliente abandona) y verificación con la imagen real; `deploy.sh` lo fuerza a `false` en production y comprueba la configuración de los contenedores en marcha. Suite QA `e2e/` (`./run.sh e2e`): `PRD-FAIL-503` → 503 y `CLI-FAIL-429` → 429, ambos con `Retry-After`, si el flag está activo; 404 si no. ✅ `clients-api`: `faults.e2e-spec.ts` (`CLI-FAIL-429` con `Retry-After: 1` y `CLI-FAIL-400` con el flag activado; ambos son clientes inexistentes por defecto; los clientes reales y `/health` no se alteran; `WARN` por fallo), `config.spec.ts` (solo `true`/`false`, el resto impide arrancar) y `faults.spec.ts` | ✅ |
| RF-28 | `GET /orders/{orderId}` y app Flutter | PDF §18 | Opc. | 5 | — | ⚪ opcional |

---

## 3. Requisitos no funcionales

| ID | Atributo | Requisito medible | Alc. | Fase | Prueba / evidencia | Estado |
|---|---|---|---|---|---|---|
| RNF-01 | Consistencia | Nunca un evento publicado sin pedido persistido. Un `PENDING` se republica en el siguiente ciclo de re-entrega del mismo registro. Un único efecto de negocio por pedido | Obl. | 3 / 4 | E2E de reanudación `PENDING`; escritura condicional; `PUBLISHED` condicional | ✅ persistir antes de publicar, `PUBLISHED` condicional y `OrderFailuresE2EIT` (reanudación `PENDING`: se republica el resultado almacenado) |
| RNF-02 | Commit de offsets | `enable.auto.commit=false`, `AckMode.RECORD`: el offset solo se confirma tras persistir y publicar. Una interrupción en cualquier punto deja un único efecto de negocio | Obl. | 4 | E2E: se mata el proceso entre persistir y confirmar → re-entrega → un solo efecto | 🟡 `enable.auto.commit=false`, `AckMode.RECORD`; offset confirmado solo tras el resultado (`KafkaAdaptersIT`); E2E de proceso muerto en F4 |
| RNF-03 | Rendimiento | Peor caso de 65 s por registro × `max.poll.records=3` < `max.poll.interval.ms` (300 s). La latencia de un pedido se acerca a la de su llamada más lenta | Obl. | 3 | Test de contexto Spring que verifica `max.poll.records=3` y `max.poll.interval.ms=300000`; WireMock en peor caso sin rebalanceo | 🟡 ✅ `WiringTest` verifica `max.poll.records=3`, `max.poll.interval.ms=300000`, `enable.auto.commit=false` y `AckMode.RECORD`; WireMock en el peor caso en F4 |
| RNF-04 | Concurrencia | Paralelismo por particiones (3); dentro de un pedido, como máximo 8 llamadas simultáneas | Obl. | 3 | Pedido de 100 ítems contra WireMock con retraso: nunca más de 8 peticiones en vuelo | 🟡 ✅ pedido de 100 ítems: nunca más de 8 peticiones en vuelo (`ProductConcurrencyTest`) |
| RNF-05 | Precisión | Ningún importe pasa por `double`: `BigDecimal` en Jackson y `Decimal128` en MongoDB | Obl. | 2 / 3 | Test de deserialización + test del tipo BSON persistido | 🟡 `Decimal128` verificado en el documento (`MongoOrderRepositoryIT`); `BigDecimal` en Jackson en F3.3 |
| RNF-06 | Observabilidad | Logs JSON con esquema común; correlación por `orderId`, `eventId` y `correlationId` (MDC propagado a los *virtual threads*); una línea por transición. Las métricas se **proponen** en el Anexo B y se implementan como opcional | Obl. (logs) / Opc. (métricas) | 0.5 / 3 / 5 | ✅ `timestamp`, `level`, `service`, `message`: `logging_test.go`, `service-json-logger.spec.ts`, `LogSchemaTest`. 🟡 correlación: test de una transición con los tres IDs | ✅ logs JSON con esquema común (`LogSchemaTest`, `logging_test.go`, `service-json-logger.spec.ts`); una línea por transición en el orden del Anexo B con `orderId`, `eventId`, `correlationId`, `partition` y `offset`, sin PII (`OrderProcessingE2EIT`). ✅ gauge obligatorio `orders_publication_pending` + alerta (`infra/observability/alerts.yml`); las demás métricas siguen siendo opcionales (F5) |
| RNF-07 | Mantenibilidad | El dominio no depende de Spring, Kafka, MongoDB, HTTP ni de DTOs de `infrastructure`; los mapeos son explícitos | Obl. | 2 | Regla ArchUnit (paquetes y DTOs) | ✅ `ArchitectureTest` (ArchUnit) |
| RNF-08 | Mantenibilidad | `clients-api` en TypeScript estricto; el controller no contiene datos ni reglas | Obl. | 1 | `npm run typecheck` (✅) + regla de dependencias (el controller no importa datos semilla ni el repositorio): ✅ `clients.controller.spec.ts` lo comprueba sobre el código fuente | ✅ |
| RNF-09 | Compatibilidad | Sin cambios incompatibles no versionados; OpenAPI generada = commiteada | Obl. | 1 / CI | ✅ Job `contracts`: `scripts/check-openapi-breaking.sh` (`oasdiff breaking --fail-on ERR` contra `main` + dos canarios en `contracts/canaries/openapi`). ✅ `products-api`: `TestCommittedSpecMatchesTheCode`. ✅ `clients-api`: `openapi-spec.spec.ts` (deriva), `openapi-contract.e2e-spec.ts` (respuestas reales contra la especificación generada y errores contra `common/problem.yaml`) y `check-openapi-breaking.sh` sin cambios incompatibles frente al contrato acordado | ✅ |
| RNF-10 | Operabilidad | Despliegue de un comando; *smoke test*; apagado con drenaje acotado y salida 0 | Obl. | 0.5 | ✅ `docker compose up --wait` + `scripts/smoke-test.sh`. 🟡 código de salida verificado de forma automática (hoy, solo manual) | 🟡 |
| RNF-11 | Portabilidad | Todo corre en contenedores y el build funciona en Linux (CI) y en Windows (desarrollo) | Obl. | 0.5 / CI | Verificado a mano en Windows (2026-12-02); 🟡 build en CI Linux | 🟡 |
| RNF-12 | Calidad | Tests, lint y typecheck en verde en cada PR; revisión de código y de seguridad antes de integrar | Obl. | CI | Checks de `ci.yml` en cada PR hacia `release` y `main` (sin *ruleset* mientras el repositorio sea privado en Free; se activa al publicarlo, ADR-005) | 🟡 |

---

## 4. Casos de uso

| ID | Actor | Flujo principal | Postcondición | Requisitos | Prueba |
|---|---|---|---|---|---|
| CU-01 Procesar pedido elegible | Productor → `order-processor` | Evento válido → cliente y productos → elegible → cálculo → `PENDING` → publica → `PUBLISHED` → commit | `APPROVED` persistido y publicado una vez | RF-01, 04–11 | E2E *happy path* |
| CU-02 Rechazar pedido no elegible | Productor → `order-processor` | Cliente inexistente, bloqueado o de otro mercado; producto inexistente, fuera del mercado o descontinuado | `REJECTED` con `reason` determinista, publicado, `totals = null` | RF-06, 10, 11 | E2E, uno por regla |
| CU-03 Desviar mensaje inválido | Productor → `order-processor` | JSON roto o regla de contrato incumplida | Mensaje original en la DLT `VALIDATION_ERROR`; nada persistido | RF-02, 03, 12 | E2E |
| CU-04 Reentrega del mismo evento | Kafka (*at-least-once*) | El mismo `eventId` llega otra vez, o dos veces a la vez | Sin segundo efecto; si estaba `PENDING`, se republica el mismo evento de salida | RF-13 | Concurrencia + E2E |
| CU-05 Revisión del pedido | Productor | Llega una `eventVersion` mayor | Documento reemplazado y nuevo evento de salida | RF-16 | E2E v1 → v2 |
| CU-06 Dependencia caída | `order-processor` | 429, 500, 502, 503, 504, timeout o conexión rechazada | Tras 3 intentos: `TECHNICAL_FAILURE` + DLT; nunca aprobación parcial | RF-18, 20, 23 | WireMock + fallos simulados en Compose |
| CU-07 *Replay* desde la DLT | Operador | Reenvía un mensaje de la DLT tras resolver la causa | El mismo evento sobrescribe su `TECHNICAL_FAILURE` y termina en `APPROVED` o `REJECTED` | RF-17 | E2E TF → *replay* → `APPROVED` |
| CU-08 Consultar producto | `order-processor` → `products-api` | `GET /products/{id}?market=` | 200, 404 con `code` de negocio, 400 o 5xx según el contrato | RF-24 | Handler test |
| CU-09 Consultar cliente | `order-processor` → `clients-api` | `GET /clients/{id}` | 200, 404 `CLIENT_NOT_FOUND`, 400 o 5xx según el contrato | RF-25 | Supertest |
| CU-10 Diagnosticar pedido "perdido" | Operador | Runbook del Anexo B: Kafka → lag → DLT → MongoDB → logs | Causa identificada con evidencia | RNF-06 | Ensayo del runbook (F4) |
| CU-11 Desplegar y revertir | Desarrollador / evaluador | PR con CI en verde → merge a `release` → `./run.sh staging` (imágenes `b2b-orders/<servicio>:<versión>` desde `git archive` + *smoke test* → `staging-verified-<versión>`) → merge a `main` → `./run.sh production` con esas mismas imágenes; si algo falla, vuelve a las imágenes anteriores | Versión sana desplegada y auditada | RNF-10, 12, RS-18h, 18j | Despliegue con imagen rota → *rollback*; production de código sin marca → rechazo (CI) |

---

## 5. Casos de abuso

| ID | Abusador | Intención / técnica | Defensa | Prueba | Alc. | Estado |
|---|---|---|---|---|---|---|
| CA-01 | Productor comprometido o con un bug | Precios manipulados (`unitPrice` 0 o mínimo) para obtener mercancía casi gratis | **El precio viene del evento y ninguna API lo valida.** Es un riesgo aceptado del diseño del enunciado (§7.4). Se registra con trazabilidad (RS-13); en producción, autenticación y ACL del productor (RS-15) y conciliación contra precios | — | Prod. | ⚪ |
| CA-02 | Productor | Números desmesurados: `quantity` 2³¹, `unitPrice` `1e999999999` (11 caracteres), 40 dígitos | RS-03a (precisión y escala comprobadas **antes** de operar) y RS-03b (topes de negocio) | Unitarias: cada caso → `VALIDATION_ERROR` en < 50 ms, nunca `UNEXPECTED_ERROR`; `-0.0` se normaliza a 0 (válido según el contrato) | Obl. | 🟡 validador ✅ y parser ✅ (`OrderCreatedParserTest`: 40 dígitos y `1e999999999`) |
| CA-03 | Productor o atacante con acceso a Kafka | Reenviar una versión antigua para revertir un pedido | Guarda de versión atómica (RS-12) | E2E v2 → v1 | Obl. | ✅ `OrderFailuresE2EIT` |
| CA-04 | Productor | Otro evento con la misma versión para sobrescribir | `VERSION_CONFLICT`: el primero gana y el conflicto queda visible | Concurrencia + E2E | Obl. | ✅ `OrderFailuresE2EIT` |
| CA-05 | Productor | Inyección NoSQL con identificadores (`{"$gt": ""}`, `$where`) | RS-01, RS-02 | Unitarias con IDs maliciosos; test del adaptador | Obl. | 🟡 F2/3 |
| CA-06 | Productor | *Path traversal* o SSRF con el `productId` en la URL (`../admin`, `%2F`, `http://…`) | RS-01, RS-02 | Test del adaptador HTTP con IDs maliciosos | Obl. | 🟡 F2/3 |
| CA-07 | Productor | Mensaje gigante, anidamiento profundo o claves duplicadas (`"unitPrice":100,"unitPrice":0`) | RS-03a, RS-20 | Unitarias del parser con *payloads* límite y claves duplicadas | Obl. | 🟡 parser ✅; mensaje gigante: tope del tópico + guarda previa (`KafkaAdaptersIT`) |
| CA-08 | Contenedor o proceso del host comprometido | Leer o alterar MongoDB o Kafka directamente | RS-10 (red y puertos), RS-15 (producción) | Prueba de aislamiento (RS-10) | Obl. / Prod. | 🟡 |
| CA-09 | Cliente interno curioso o comprometido | Enumerar clientes y productos | Sin datos sensibles en las respuestas (RS-16); en producción, identidad de servicio y *rate limiting* | — | Prod. | ⚪ |
| CA-10 | Productor | Inyección en logs (CRLF, secuencias de escape en IDs o en `eventId`) | RS-06 (JSON escapado), RS-20 (sin copiar cabeceras entrantes), RS-03b (patrón para `eventId`, CA-24) | Test de log con valores maliciosos | Obl. | 🟡 F2 |
| CA-11 | Atacante con escritura en la DLT o en la entrada | Mensaje falso reprocesado por un operador | El *replay* revalida todo (RS-01); herramienta de *replay* auditada (T-28); ACL en producción | E2E de *replay* con mensaje inválido | Obl. | 🟡 F4 |
| CA-12 | Cliente de las APIs | `X-Correlation-Id` enorme o con caracteres de control | Máx. 128 caracteres y juego de caracteres validado; si no cumple, se reemplaza (RS-01, RS-06) | Unitarias del middleware de correlación | Obl. | 🟡 F1 |
| CA-13 | Dependencia lenta | Retener al worker con respuestas lentas | RS-04, RS-14, semáforo por pedido | WireMock con retrasos | Obl. | 🟡 adaptador HTTP ✅ (WireMock con retrasos, presupuesto de 10 s con cancelación); E2E en F3.4 |
| CA-14 | Atacante de cadena de suministro | Imagen base, paquete o distribución alterados | RS-11 | Jobs de CI (RS-11) | Obl. | 🟡 CI; 🟡 CI; dependencias de order-processor: overrides + excepción con fecha, ADR-006 |
| CA-15 | Desarrollador descuidado | Commitear un secreto o meter un `.env` en una imagen | RS-05 | Job `gitleaks` | Obl. | 🟡 CI |
| CA-16 | Cualquier usuario con escritura en el repo, o autor de un PR | Workflow con `runs-on: self-hosted` o un workflow reutilizable externo para ejecutar código fuera de los runners de GitHub; `pull_request_target` o inyección de scripts para robar el `GITHUB_TOKEN` | RS-18a, f, g | No existe runner propio (ADR-005); `check-workflow-runners.sh`, `zizmor` y `actionlint` en CI | Obl. (CD) | 🟡 CI: controles detectivos (un PR puede modificarlos) hasta proteger `release` y `main` con revisión de CODEOWNERS al publicar el repositorio (RS-18b) |
| CA-17 | Productor | Inflar `eventVersion` (2³¹−1 o más) para bloquear el pedido: toda revisión legítima queda `STALE`; desbordamiento al mapear a `int` | RS-03b (`eventVersion ≤ 2³¹−1`, tipo `long`) + alerta por salto de versión | Unitaria en los límites; E2E v = 2³¹−1 seguido de v2 | Obl. | 🟡 validador ✅ (límites 1 y 2³¹−1); E2E en F4 |
| CA-18 | Productor u operador | *Replay* de un TF con *payload* modificado y la misma identidad (`eventId`, `eventVersion`) | T-28: hash del *payload* en el documento TF; si difiere → `VERSION_CONFLICT` | E2E de *replay* alterado | Obl. | 🟡 F3/4 |
| CA-19 | Productor | Aprovechar cambios de segmento, estado o régimen entre versiones, o provocar un TF para re-evaluar más tarde | Política S9: se evalúa con los datos vigentes al procesar; el *snapshot* guarda segmento, régimen, estados y `evaluatedAt` | E2E: v1 `WHOLESALE` → cambio a `RETAIL` → v2 sin descuento con *snapshot* coherente | Obl. | 🟡 F4 |
| CA-20 | Productor | Explotar el redondeo con muchas líneas diminutas (impuesto de 0.00 por línea, `unitPrice` 0.004) | RS-03b: escala de `unitPrice` ≤ 2; métrica de pedidos con impuesto 0 y régimen ≠ `EXEMPT` | *Property-based test*: \|Σ redondeado − exacto\| ≤ 0.005 · n; casos 0.01, 0.03, 0.004 | Obl. | 🟡 F2 |
| CA-21 | Productor | Jugar con el umbral de descuento (20 → 19 entre versiones); duplicar un producto por mayúsculas (`PRD-001` / `prd-001`) | Unicidad con la misma canonicalización que la API (sensible a mayúsculas en ambas, documentado); `eventVersion` en la salida | Unitarias 19/20/21; unicidad con variantes de mayúsculas | Obl. | ✅ `PricingTest` (19/20/21), `OrderValidatorTest` (mayúsculas) |
| CA-22 | Productor | Asignación masiva: campos extra (`status`, `totals`, `taxRate`, claves `$` o con punto) | DTO cerrado; se persisten solo campos de dominio, nunca el evento crudo (API3:2023) | Unitaria: campos extra → resultado idéntico; ninguna clave `$` en el documento | Obl. | 🟡 F2/3 |
| CA-23 | Productor | Totales que superan la precisión de `Decimal128` y hacen fallar la persistencia → `UNEXPECTED_ERROR` | RS-03b (topes de `quantity` y `unitPrice`; el total cabe en `Decimal128`) | Unitaria en los límites | Obl. | 🟡 F2 |
| CA-24 | Productor | `eventId` o `channel` con CRLF o caracteres de control, que llegan a cabeceras HTTP, a la DLT y al MDC | Patrón para `eventId` (identificador o ULID) y `channel` (RS-03b) | Unitaria con `\r\n` → `VALIDATION_ERROR` | Obl. | ✅ `OrderValidatorTest` |

---

## 6. Requisitos de seguridad

Basados en OWASP ASVS 5.0, OWASP API Security Top 10 (2023) y OWASP Top 10 CI/CD Security Risks.

| ID | Requisito | Referencia | Verificación | Alc. | Fase | Estado |
|---|---|---|---|---|---|---|
| RS-01 | **Validación estricta de entrada** en eventos y APIs: tipos, rangos, lista cerrada de valores y patrón `^[A-Za-z0-9_-]{1,64}$` para `orderId`, `clientId` y `productId` (en el contrato vigente) | ASVS V2 · CWE-20 | Unitarias del validador, una por regla | Obl. | 1–2 | 🟡 |
| RS-02 | **Sin intérpretes alimentados por la entrada**: consultas de MongoDB con valores tipados (nunca operadores u objetos del evento); URLs con plantilla y codificación | ASVS V1 · CWE-943 · CWE-918 | Tests de adaptador con entradas maliciosas | Obl. | 3 | 🟡 |
| RS-03a | **Límites del parser** (no rompen eventos válidos): mensaje ≤ 256 KiB (`max.message.bytes` del tópico `orders.created.v1`, más una guarda previa al parseo en el consumidor que lo envía a la DLT como `PAYLOAD_TOO_LARGE`; `max.partition.fetch.bytes` y `fetch.max.bytes` de 1 MiB son solo el techo del cliente); `StreamReadConstraints` de Jackson con anidamiento ≤ 20, longitud de número ≤ 30 y de cadena acotada; cada número se convierte a `BigDecimal` y, **antes** de cualquier operación (`setScale`, `stripTrailingZeros`, aritmética, `toPlainString`), se comprueban dos condiciones baratas: `precision() ≤ 18` y escala en la ventana `−9 ≤ scale() ≤ 18`. `1e999999999` y `1e-999999999` tienen precisión 1 y solo los detiene la escala (la notación exponencial se admite si el valor resultante cumple los topes de RS-03b); cabeceras HTTP ≤ 16 KiB | ASVS V2 · CWE-770 · CWE-400 | Unitarias con `1e999999999`, 40 dígitos, anidamiento 100 → `VALIDATION_ERROR` en < 50 ms | Obl. | 1–2 | 🟡 ✅ parser: anidamiento ≤ 20, número ≤ 30 caracteres, cadena ≤ 1000, `BigDecimal`, sin coerción (`OrderCreatedParserTest`); `1e999999999` llega al validador y se rechaza en < 500 ms; `max.partition.fetch.bytes`/`fetch.max.bytes` = 1 MiB; cabeceras HTTP ✅ |
| RS-03b | **Topes de negocio** (cambio **incompatible** para el productor, como S2; **acordado con el dueño del contrato el 2026-12-02**): escala de `unitPrice` ≤ 2 sobre el valor (`stripTrailingZeros().scale() ≤ 2`: `82.000` es válido, `0.004` no); `0 ≤ unitPrice ≤ 10⁹`; `1 ≤ quantity ≤ 1 000 000`; `1 ≤ eventVersion ≤ 2³¹−1`; patrón de identificador para `eventId` y `channel` | ASVS V2 · CWE-1284 | ✅ JSON Schema de `orders.created.v1` actualizado (la escala se valida en el consumidor, ver `contracts/README.md`); 🟡 unitarias del validador en los límites | Obl. | 0 → 2 | ✅ contrato y validador (`OrderValidatorTest`) |
| RS-04 | **Timeouts en todo I/O**: servidores HTTP, clientes HTTP, MongoDB, productor de Kafka, sondas | ASVS V13 · CWE-1088 · CWE-400 | Configuración + WireMock | Obl. | 0.5–3 | ✅ servidores Go y Nest / 🟡 Tomcat de `order-processor` (`connection-timeout`, `keep-alive-timeout`) / 🟡 clientes |
| RS-05 | **Sin secretos en el repositorio ni en las imágenes** | ASVS V13 · CWE-798 | `.dockerignore` + job `gitleaks detect --exit-code 1` | Obl. | 0.5 / CI | ✅ `.dockerignore` / 🟡 CI |
| RS-06 | **Logs seguros**: JSON escapado; nunca nombre del cliente, identificación fiscal, *payload* completo ni secretos; `correlationId` validado | ASVS V16 · CWE-117 · CWE-532 | Test de formato (✅); `products-api`: correlación validada o regenerada, `X-Order-Id` inseguro descartado, sin valores de *query* en el log de acceso, y las cabeceras de trazabilidad nunca provocan un 400 (✅ `router_test.go`, `problem_test.go`); test que captura los logs de un flujo E2E y busca los campos prohibidos. ✅ `clients-api`: correlación validada o regenerada, `X-Order-Id` inseguro descartado, sin valores de *query* ni nombres de cliente en el log de acceso, cabeceras de trazabilidad largas nunca provocan 400 (`clients.e2e-spec.ts`, `correlation.middleware.spec.ts`, `service-json-logger.spec.ts`) | Obl. | 0.5 / 4 | 🟡 |
| RS-07 | **Errores genéricos**: RFC 9457 sin *stack trace*; nada de eso en la DLT | ASVS V16 · CWE-209 | Tests de handler y de cabeceras de la DLT. ✅ `products-api`: 5xx y *panic* sin causa, valores rechazados no repetidos en `detail`, `instance` escapado (`router_test.go`, `problem_test.go`). ✅ `clients-api`: 5xx con detalle genérico y causa solo en el log, sin repetir valores rechazados, `instance` escapado (`clients.e2e-spec.ts`, `problem-mapper.spec.ts`) | Obl. | 1 / 3 | 🟡 la DLT no lleva *stack trace* ni mensajes de excepción (solo clase) — `KafkaAdaptersIT` |
| RS-08 | **Cabeceras de seguridad HTTP** y nada que identifique el framework, en los **tres** servicios | ASVS V3 · API8:2023 | e2e de cabeceras por servicio (`nosniff`, `no-store`, CSP `default-src 'none'`, `no-referrer`, sin `X-Powered-By` ni HSTS: `hardening.e2e-spec.ts` en `clients-api`) | Obl. | 0.5 / 1 | ✅ `clients-api`, `products-api` (`TestSecurityHeadersOnEveryResponse`) / 🟡 `order-processor` |
| RS-09 | **Mínimo privilegio en contenedores**: no root, solo lectura, `cap_drop: ALL`, `no-new-privileges`, límites de CPU, memoria y procesos. Excepciones justificadas: Kafka y MongoDB sin `read_only`; MongoDB arranca como root con 4 *capabilities* (motivo en `docker-compose.yml`); `kafka-init` (trabajo de un solo uso) sin `read_only` ni límites de CPU y memoria, pendiente de endurecer | CIS Docker · CWE-250 | Job de CI: `docker compose config --format json` + `jq` falla si un servicio no cumple y no está en la lista de excepciones; `hadolint` | Obl. | 0.5 / CI | ✅ servicios propios y política automatizada (`scripts/check-container-policy.sh`, probada con una mutación) / 🟡 primera ejecución en CI |
| RS-10 | **Aislamiento de red**: entre contenedores, solo `order-processor` alcanza Kafka y MongoDB; la red `data` es `internal` (sin salida); el despliegue de CD no publica Kafka ni MongoDB en el host (los puertos de desarrollo viven en `docker-compose.override.yml`); desarrollo, staging y production son proyectos de Compose distintos, así que un `compose` manual no toca los despliegues | ASVS V13 · CWE-668 | Pruebas de aislamiento en el *smoke test*: `docker run --rm --network <proyecto>_apps busybox nc -z -w 5 kafka 9092` (y `mongodb 27017`) **falla** (las imágenes de los servicios no traen `nc`); en el despliegue de CD, `127.0.0.1:27017` no responde | Obl. | 0.5 / CI | ✅ redes separadas, prueba de aislamiento en el *smoke test*, sin puertos de Kafka ni MongoDB en staging/production (verificado) / 🟡 red `data` `internal` |
| RS-11 | **Cadena de suministro**: versiones exactas, *digests* (`@sha256`) mantenidos por Dependabot o Renovate, lockfiles, checksum de la distribución de Maven (`distributionSha256Sum`) y `-C`, escaneo de CVE y de imágenes | ASVS V15 · OWASP A06/A08:2021 | Jobs: `osv-scanner`, `govulncheck`, `npm audit --omit=dev`, `dependency-check`, `trivy image`; fallan con Crítica/Alta con corrección disponible | Obl. | 0.5 / CI | ✅ la imagen QA (`e2e/`) y su *lockfile* están cubiertos por las mismas reglas (excepciones con fecha en `osv-scanner.toml`, instalación sin *scripts*); imágenes base con versión exacta, lockfiles (los manifiestos usan rangos), checksum de Maven, `--ignore-scripts` en `clients-api` (Dockerfile y `run.sh`) / 🟡 *digests* y escaneos; order-processor: `tomcat.version` 10.1.62, `jackson-bom.version` 2.21.9 y `log4j2.version` 2.25.6 sobrescritos en el pom; excepción con fecha (hasta 2027-03-01) para GHSA-j9f9-w8pj-32f8 y GHSA-pc63-qcmh-9cmg de `spring-webmvc` en `osv-scanner.toml`, salida = Spring Boot 4 ([ADR-006](adr/006-spring-webmvc-cve-exception.md)); `osv-scanner` limpio |
| RS-12 | **Integridad de datos**: escrituras condicionales atómicas, guarda de versión, `writeConcern: majority` | ASVS V15 · CWE-362 | Concurrencia real contra MongoDB | Obl. | 3 | 🟡 ✅ escrituras condicionales y `PUBLISHED` condicional contra MongoDB real; `w: majority` y `readPreference: primary` en el cliente |
| RS-13 | **Trazabilidad y auditoría**: IDs y transiciones en logs; ubicación original y causa en la DLT; *replay* y despliegues auditados | ASVS V16 · CWE-778 | E2E de cabeceras DLT; log de auditoría del pipeline | Obl. | 3 / 4 / CI | ✅ IDs y transiciones en logs; ubicación original y causa en la DLT (`OrderFailuresE2EIT`). 🟡 *replay* y despliegues auditados (herramienta de *replay* no implementada) |
| RS-14 | **Disponibilidad**: semáforo por pedido, presupuesto de tiempo; alertas si el lag de una partición no baja en 5 min, si la DLT recibe más de 10 mensajes/min durante 5 min, o si un pedido recibe una `eventVersion` que salta más de 100 respecto a la vigente (CA-17) | API4:2023 | WireMock y E2E; test de la regla de alerta | Obl. (lógica) / Opc. (alertas) | 3 / 5 | 🟡 |
| RS-15 | **Autenticación y cifrado entre componentes**: SASL_SSL o mTLS con ACL por tópico y por *consumer group* en Kafka; MongoDB con usuarios de mínimo privilegio y TLS; identidad de servicio entre APIs | ASVS V12, V13 · API2:2023 · CWE-306 | — | Prod. | — | ⚪ fuera del alcance local (documentado) |
| RS-16 | **Minimización de datos**: contratos sin identificación fiscal, contactos ni costos; *snapshot* mínimo del cliente, sin nombre | ASVS V14 · API3:2023 | Regla Spectral que rechaza propiedades `taxId`, `email`, `phone`, `cost` en respuestas y eventos, y `name` del cliente en los eventos y en el documento persistido (los productos sí pueden llevar nombre) | Obl. | 1 / CI | 🟡 |
| RS-17 | **Controles de seguridad en CI**: SAST (Semgrep o CodeQL), SCA (RS-11), secretos (RS-05), análisis de workflows (RS-18) y, cuando existan endpoints de negocio, DAST con OWASP ZAP | OWASP SAMM | Jobs obligatorios en el ruleset de `main` | Obl. (SAST, SCA, secretos) / Opc. (DAST) | CI | 🟡 |
| RS-18a | **El runner propio solo despliega**: build, tests y escaneos en runners alojados por GitHub; el runner propio solo ejecuta el job `deploy` de `deploy.yml` desde `release` o `main`. **Control preventivo:** *hook* de inicio de job en la imagen del runner, construida desde `origin/main`. **Control detectivo:** `scripts/check-workflow-runners.sh` en CI | CICD-SEC-4 | Matriz de entornos del *hook*; rama señuelo en el primer despliegue real; `check-workflow-runners.sh` con variantes maliciosas | Obl. (CD) | CI | ⚪ retirado (ADR-005): no hay runner propio. Se conserva `check-workflow-runners.sh` en CI, ahora exigiendo runners de GitHub en **todos** los workflows, para que no vuelva a aparecer uno sin un ADR |
| RS-18b | **`main` protegida** (ruleset): PR obligatorio, checks requeridos, sin push directo ni *force-push*; CODEOWNERS en `.github/**`, `contracts/**`, `docker-compose.yml` y `Dockerfile` | CICD-SEC-1 | Configuración del ruleset + push directo rechazado | Obl. (CD) | CI | ⚪ no disponible en Free con repo privado; se activa (`release` y `main`) al hacer público el repositorio (README, *Al hacer público el repositorio*) |
| RS-18c | **Supuesto documentado: un único colaborador con escritura.** Si entra otro: mover el repo a una organización y usar un *runner group* (solo existen en organizaciones) limitado a `deploy.yml@refs/heads/main`, o un agente de despliegue disparado por *webhook* firmado | CICD-SEC-5 | Lista de colaboradores revisada por fase | Obl. (CD) | CI | ✅ supuesto documentado (CODEOWNERS); con ADR-005 ya no hay runner que proteger, así que solo afecta a la disciplina de ramas |
| RS-18d | **Runner efímero**: `--ephemeral` (contenedor nuevo por job), sin `network_mode: host`, usuario no root en el contenedor, credenciales del runner no persistentes; el token de registro (vida corta) nunca va al repositorio | CICD-SEC-7 | `docker inspect` del runner; dos jobs seguidos no comparten workspace | Obl. (CD) | CI | ⚪ retirado (ADR-005): no hay runner propio |
| RS-18e | **Socket de Docker**: montar el socket del host equivale a root. Se documenta como riesgo aceptado en local (ADR del CI/CD) o se usa un daemon dedicado (DinD o *rootless*). Un *socket proxy* sin autorización **no** cuenta como mitigación | CICD-SEC-7 | ADR-004 | Obl. (CD) | CI | ⚪ retirado (ADR-005): ningún sistema externo recibe el socket. `run.sh` usa el Docker de quien lo ejecuta, con sus propios permisos |
| RS-18f | **Mínimo privilegio del `GITHUB_TOKEN`**: `permissions: {}` por defecto y permisos mínimos por job; permisos del repositorio en *read*; `checkout` con `persist-credentials: false` | CICD-SEC-5 | `zizmor` (`excessive-permissions`) | Obl. (CD) | CI | ✅ `zizmor` sin hallazgos en local y en CI (PR #4) |
| RS-18g | **Acciones seguras**: acciones de terceros fijadas por SHA completo (Dependabot `github-actions`); sin `pull_request_target`; ningún `${{ github.event.* }}` dentro de `run:` (pasar por `env:`) | CICD-SEC-3, 4 | `zizmor` (`unpinned-uses`, `template-injection`, `dangerous-triggers`) | Obl. (CD) | CI | 🟡 acciones fijadas por SHA, `zizmor` y `actionlint` sin hallazgos en local y en CI (PR #4); sin disparador `push`, así que las cachés del CI nunca alimentan un artefacto publicado. Detectivo hasta activar RS-18b |
| RS-18h | **Integridad del artefacto**: la imagen se construye en CI (runners de GitHub) y se publica en GHCR; el despliegue usa el `@sha256` devuelto por la misma ejecución (nunca `build:` ni etiquetas mutables en el runner); `main` no construye: promueve los *digests* del mismo árbol de código probado en `release`. Las atestaciones de procedencia no existen en repos privados con Free (ADR-004 §2) | CICD-SEC-9 | Un árbol de código sin imágenes de `release` hace fallar el despliegue de `main` | Obl. (CD) | CI | 🟡 adaptado (ADR-005): las imágenes se construyen en local desde `git archive`, etiquetadas con el árbol de código (árbol de trabajo limpio obligatorio); production no reconstruye y despliega la propia etiqueta `staging-verified-<versión>`. Sin registro ni atestación: la marca es local y quien tiene acceso al Docker podría crearla a mano (riesgo aceptado en ADR-005) |
| RS-18i | **Secretos de despliegue** como *environment secrets* (o, si el plan no ofrece *environments* en repos privados, secretos de repositorio usados solo por el job `deploy`, junto con el supuesto de RS-18c); nunca en `.env` del runner ni en `environment:` del compose; sin depuración de pasos | CICD-SEC-6 | gitleaks; `docker inspect` sin secretos en `Env` | Obl. (CD) | CI | ✅ ni el CI ni el despliegue usan secretos (ADR-005) |
| RS-18j | **Despliegue seguro y reversible**: `concurrency` sin cancelación, `timeout-minutes`; *rollback* al *digest* anterior si falla el *smoke test*; registro de quién, qué commit y qué *digest* | CICD-SEC-1, 10 · CWE-778 | E2E del pipeline con *smoke test* fallido → *rollback* | Obl. (CD) | CI | 🟡 *rollback* verificado con una imagen rota en staging (diseño anterior); el CI ejecuta staging → production con `run.sh` en cada PR; falta repetir la prueba de *rollback* con `run.sh`. `deploy.sh` registra usuario del sistema (orientativo), fecha y versión desplegada |
| RS-19 | **Consumo seguro de APIs**: `order-processor` valida las respuestas de las dependencias (cuerpo ≤ 64 KiB, `Content-Type` estricto, sin seguir redirecciones, enum desconocido = error definitivo) | API10:2023 | WireMock: cuerpo de 10 MB, 302 y enum nuevo → error definitivo | Obl. | 3 | 🟡 ✅ cuerpo ≤ 64 KiB, `Content-Type` estricto, sin redirecciones, enum desconocido y claves duplicadas = definitivo (`HttpEnrichmentAdapterTest`); 10 MB probado con el tope reducido a 4 KiB |
| RS-20 | **Deserialización segura**: el listener consume bytes y parsea a un DTO fijo (sin cabeceras de tipo `__TypeId__`, sin `trusted.packages=*`); detección de claves duplicadas y de tokens sobrantes; validación y mapeo desde el **mismo** árbol parseado; el publicador de la DLT descarta las cabeceras entrantes `x-*`, `kafka_*` y `__*` | ASVS V1 · CWE-502 · CWE-436 | Unitarias: `__TypeId__` ajeno y clave duplicada → `VALIDATION_ERROR`; `x-error-category` falso → la DLT lleva solo la propia | Obl. | 2 / 3 | 🟡 ✅ DTO fijo sin `__TypeId__` ni clases desde el cable, claves duplicadas y tokens sobrantes → `VALIDATION_ERROR`; la DLT descarta cabeceras entrantes (`KafkaAdaptersIT`) |

---

## 7. Modelo de amenazas (STRIDE)

### 7.1 Diagrama de flujo de datos y límites de confianza

```mermaid
flowchart LR
    subgraph EXT[Fuera de confianza]
        P[Productor de pedidos]
        D[Consumidores aguas abajo]
        DEV[Desarrollador / ramas]
    end
    subgraph GH[GitHub]
        REPO[Repositorio y workflows]
        GHR[Runners alojados: build, tests, escaneos]
    end
    subgraph HOST[Host local]
        RUN[run.sh: build y deploy]
        DOCKER[Docker daemon]
        subgraph DATA[Red data]
            K1[(orders.created.v1)]
            K2[(orders.processed.v1)]
            K3[(orders.processing.dlt)]
            M[(MongoDB)]
        end
        subgraph APPS[Red apps]
            PA[products-api]
            CA[clients-api]
        end
        OP[order-processor]
        LOG[(Logs json-file)]
    end
    OPS[Operador]

    P -- TB1 --> K1 --> OP
    OP -- TB2 --> PA
    OP -- TB2 --> CA
    OP --> M
    OP --> K2 -- TB3 --> D
    OP --> K3
    OPS -- TB4 --> K3
    OPS -- TB4 replay --> K1
    DEV -- TB6 --> REPO --> GHR
    DEV -- TB5 --> RUN
    RUN -- socket --> DOCKER
    OPS -- TB7 puertos 127.0.0.1 --> K1
    OPS -- TB7 --> M
    OP --> LOG
```

`DOCKER` controla todos los contenedores y el host.

| Límite | Qué cruza | Riesgo principal |
|---|---|---|
| TB1 Productor → Kafka | Eventos de pedido | Entrada no confiable: manipulación, inyección, desbordamiento, deserialización |
| TB2 `order-processor` → APIs | Consultas HTTP | Fallos y latencia; SSRF a través del identificador; respuestas maliciosas |
| TB3 Kafka → consumidores | Resultados | Duplicados (*at-least-once*); resultados falsos si otro puede escribir |
| TB4 Operador → DLT, entrada | *Replay* | Mensajes falsos o alterados, sin auditoría |
| TB5 Desarrollador → `run.sh` → Docker | Build y despliegue local | Construir y ejecutar código del checkout; quien lo hace ya controla su Docker, así que no hay escalada |
| TB6 Desarrollador → repo → runners de GitHub | Código de workflows | Un PR con un workflow malicioso; sin secretos ni runner propio, su alcance es una máquina efímera de GitHub y el `GITHUB_TOKEN` de solo lectura |
| TB7 Host → puertos publicados | Kafka y MongoDB sin autenticación | Cualquier proceso del host lee o escribe tópicos, offsets y la base |

### 7.2 Metodología de riesgo

- **Probabilidad (P)** e **impacto (I)** en B (bajo), M (medio), A (alto). El impacto C (crítico) se reserva para
  el compromiso del host o de todos los datos.
- **Inherente** = P × I sin mitigación, con esta matriz:

| P \ I | B | M | A | C |
|---|---|---|---|---|
| **B** | B | B | M | A |
| **M** | B | M | A | A |
| **A** | M | A | A | C |

- **Residual** = el mismo cálculo con la probabilidad reducida por las mitigaciones **planificadas** y
  verificadas. Si la mitigación no está ✅, el residual vale solo como objetivo.
- Las mitigaciones **no** reducen el impacto. Por eso, una amenaza de impacto A nunca baja de M aunque sea
  improbable: sigue necesitando una prueba automatizada que demuestre el control. Con impacto C, el mínimo es A.

### 7.3 Matriz de amenazas

| ID | Elemento | STRIDE | Amenaza | P | I | Inh. | Mitigación | Res. | Verificación | Alc. | Estado |
|---|---|---|---|---|---|---|---|---|---|---|---|
| T-01 | `orders.created.v1` | S | Un productor no autorizado publica pedidos | M | A | A | RS-15 (ACL de escritura); en local, límite de confianza documentado | A local / M prod | — | Prod. | ⚪ local |
| T-02 | Evento de entrada | T | Precios manipulados (CA-01) | M | A | A | Riesgo aceptado (§7.4) + trazabilidad | A | — | Prod. | ⚪ |
| T-03 | Evento de entrada | T | Cantidades, exponentes o versiones desmesurados (CA-02, CA-17, CA-23) | M | A | A | RS-03a, RS-03b | M | Unitarias en los límites | Obl. | 🟡 validador ✅ y parser ✅ |
| T-04 | Evento de entrada | T | Inyección NoSQL, *path traversal* o SSRF por identificadores (CA-05, CA-06) | M | A | A | RS-01, RS-02 | M | Tests de adaptadores | Obl. | 🟡 F2/3 |
| T-05 | Evento de entrada | D | Mensajes gigantes, *JSON bomb*, 10⁴ ítems (CA-07) | M | M | M | RS-03a | B | Unitarias con *payloads* límite | Obl. | 🟡 parser ✅ (`StreamReadConstraints`) |
| T-06 | `order-processor` | T | Reentrega, versión vieja o misma versión sobrescriben el resultado (CA-03, CA-04) | A | A | A | RS-12 | M | Concurrencia real + E2E | Obl. | ✅ concurrencia real + `OrderFailuresE2EIT` |
| T-07 | `order-processor` | R | No poder demostrar qué evento produjo un resultado ni por qué se rechazó | M | M | M | RS-13: `eventId`, `sourceEventId`, `reason`, *snapshot*, logs por transición | B | E2E y logs | Obl. | ✅ logs por transición y DLT con causa (E2E) |
| T-08 | `order-processor` → APIs | D | Una dependencia lenta o caída retiene al worker (CA-13) | A | M | A | RS-04, RS-14, semáforo | B | WireMock con retrasos | Obl. | 🟡 adaptador HTTP ✅; E2E en F3.4 |
| T-09 | `order-processor` | D | Avalancha a la DLT durante la caída de una API | M | M | M | Alerta por tasa de DLT; pausar el consumo (opcional) | M | Regla de alerta (F5) | Opc. | 🟡 F5 |
| T-10 | APIs | S | Un contenedor se hace pasar por una API (sin identidad de servicio) | B | A | M | RS-10 (redes); RS-15 (mTLS) | M | Prueba de aislamiento | Obl. / Prod. | 🟡 / ⚪ mTLS |
| T-11 | APIs | I | *Stack traces*, cabeceras que revelan el framework o datos fiscales en respuestas | M | M | M | RS-07, RS-08, RS-16 | B | e2e de cabeceras y de errores | Obl. | 🟡 (✅ `clients-api` y `products-api`; `/openapi.json` se expone a propósito: es el contrato público del repositorio) |
| T-12 | Servidores HTTP (los tres) | D | *Slowloris*, cabeceras enormes, peticiones lentas | M | M | M | RS-03a, RS-04 | B | Configuración revisada | Obl. | 🟡 (✅ Go y Nest; Tomcat pendiente); Tomcat 10.1.62 (corrige CVE); límites de cabeceras aún sin configurar |
| T-13 | MongoDB | T / I | Acceso directo sin credenciales desde un contenedor o un proceso del host (CA-08, TB7) | M | A | A | RS-10 (red `data`, sin puertos en CD), RS-15 | M | Prueba de aislamiento | Obl. / Prod. | 🟡 |
| T-14 | MongoDB | T | Pérdida de una escritura confirmada en un *failover* (evento sin pedido) | B | A | M | RS-12: `writeConcern: majority` | M | Configuración + test | Obl. | 🟡 `writeConcern: majority` configurado (`MongoClientFactory`); sin test de *failover* (un solo nodo) |
| T-15 | Kafka (salida y DLT) | I | La DLT guarda *payloads* originales con datos comerciales; lectura por cualquiera con acceso a Kafka | M | M | M | Retención de 14 días; sin puertos de host en CD (RS-10); ACL de lectura (RS-15) | B | Configuración de tópicos | Obl. / Prod. | ✅ retención / 🟡 |
| T-16 | DLT / *replay* | T | Mensaje falso inyectado y reprocesado (CA-11) | M | A | A | RS-01 en el *replay*; ACL de escritura (RS-15) | M | E2E de *replay* inválido | Obl. | 🟡 F4 |
| T-17 | Logs | T / I | Inyección en logs (CA-10, CA-12, CA-24); PII o secretos en logs | M | M | M | RS-06, RS-03b (patrón de `eventId`) | B | Tests de formato y de campos prohibidos | Obl. | 🟡 ✅ formato; identificadores del cable solo entran en MDC, logs y cabeceras de la DLT si cumplen el patrón (`SafeIds`) |
| T-18 | Contenedores | E | Escapar o escalar desde un contenedor comprometido | B | A | M | RS-09 | M | Job `jq` + `hadolint` | Obl. | 🟡 (✅ servicios propios) |
| T-19 | Imágenes y dependencias | T | Imagen, paquete o distribución alterados (CA-14) | M | A | A | RS-11 | M | Jobs de escaneo | Obl. | 🟡 CI; 🟡 CI; dependencias de order-processor: overrides + excepción con fecha, ADR-006 |
| T-20 | Repositorio | I | Secretos commiteados o empaquetados (CA-15) | M | A | A | RS-05 | M | Job `gitleaks` | Obl. | 🟡 CI |
| T-21 | Contratos | T | Un cambio incompatible llega a producción | M | A | A | RNF-09 + CODEOWNERS | M | Job `contracts`: `check-openapi-breaking.sh` contra la rama destino, con canarios; también falla si se borra una especificación | Obl. | 🟡 CI (✅ `products-api`) |
| T-22 | *Consumer group* | S / T | Un cliente con acceso a Kafka se une al `group.id`, resetea o confirma offsets: pedidos saltados o repetidos (TB7) | M | A | A | Sin puerto 9094 en CD (RS-10); en producción, ACL sobre el grupo y alerta por salto de offset sin procesamiento | M | Prueba de aislamiento; regla de alerta | Obl. / Prod. | 🟡 |
| T-23 | `orders.processed.v1` | S | Un tercero publica un `APPROVED` falso | M | A | A | ACL de escritura solo para `order-processor` (RS-15); consumidores verifican contra la fuente si exigen no repudio | A local | — | Prod. | ⚪ local |
| T-24 | Cabeceras Kafka de entrada | T / E | `__TypeId__` para forzar la clase destino (CWE-502); cabeceras `x-*` falsas copiadas a la DLT para engañar al operador | M | A | A | RS-20 | M | Unitarias de RS-20 | Obl. | 🟡 ✅ `KafkaAdaptersIT`: cabeceras `x-*`, `kafka_*` y `__*` entrantes no se copian |
| T-25 | Parser de eventos | T | Claves JSON duplicadas: el validador ve un valor y el mapeo otro (CWE-436) | M | A | A | RS-20 | M | Unitaria de clave duplicada | Obl. | 🟡 ✅ `OrderCreatedParserTest` |
| T-26 | Parser / cálculo | D | `1e999999999` agota CPU o memoria; con `ExitOnOutOfMemoryError` el proceso muere antes de la DLT y entra en bucle: partición bloqueada | M | A | A | RS-03a (precisión y escala comprobadas antes de operar) | M | Unitaria en < 50 ms | Obl. | 🟡 ✅ `1e999999999` no agota CPU ni memoria (parser + validador) |
| T-27 | `order-processor` | D | Un mensaje envenenado clasificado como transitorio bloquea la partición sin alerta | B | A | M | Lista cerrada de excepciones transitorias (propuesta §6); alerta de lag | M | Test de clasificación | Obl. | 🟡 F3 |
| T-28 | DLT / *replay* | T / R | *Replay* de un TF con *payload* alterado y la misma identidad; sin registro de quién lo hizo (CA-18) | M | A | A | Hash del *payload* en el documento TF (distinto → `VERSION_CONFLICT`); *replay* solo con herramienta que no edita y añade `x-replayed-by`, con log de auditoría | M | E2E de *replay* alterado | Obl. | 🟡 F3/4 |
| T-29 | Kafka (todos los tópicos) | D / T | `CreateTime` del productor muy en el futuro o en el pasado: retención alterada o métricas negativas | B | M | B | `message.timestamp.type=LogAppendTime` o límites `message.timestamp.*.max.ms` en los tópicos | B | Configuración en `create-topics.sh` | Obl. | ✅ `create-topics.sh` fija `message.timestamp.type=LogAppendTime` y `max.message.bytes` (256 KiB / 512 KiB en la DLT), idempotente y también sobre tópicos existentes (`TopicProvisioningIT`) |
| T-30 | Logs (`json-file`) | R | Una avalancha de mensajes inválidos rota los logs y borra la evidencia; acciones del operador sin rastro | M | M | M | Muestreo de logs repetidos; logs fuera del host (opcional); auditoría de *replay* y despliegue | B | Prueba con inválidos: la evidencia de un pedido sobrevive | Obl. / Opc. | 🟡 F4 |
| T-31 | *Actuator* y métricas | I / D | Exponer `env`, `heapdump` o métricas con etiquetas de `orderId` o `clientId` (fuga y cardinalidad) | M | M | M | Exposición en lista cerrada; puerto de gestión separado y sin publicar; etiquetas sin IDs | B | `GET /env` → 404 (✅ en `HealthEndpointTest`); test de etiquetas al añadir métricas | Obl. / Opc. | ✅ lista cerrada (`health` y `prometheus`; `HealthEndpointTest` también comprueba que el gauge no lleva etiquetas ni `ORD-`/`CLI-`/`orderId`/`clientId` en la salida) / 🟡 puerto separado (F5) |
| T-32 | Contratos / CI | T | Un PR "relaja" la validación sin romper la compatibilidad (quita `pattern` o `maxItems`): `oasdiff` no lo detecta | M | A | A | CODEOWNERS en `contracts/**` y `.github/**`; test de invariantes de seguridad del esquema | M | Job de contratos | Obl. | 🟡 CI |
| T-33 | Entrega local | T | Llega a production una imagen distinta de la que pasó staging (reconstrucción, etiqueta reutilizada o código sin commitear) | M | A | A | RS-18h: versión = árbol de git, build desde `git archive`; la marca la escribe QA (`./run.sh e2e staging`, solo si la suite pasa, para la versión derivada de las imágenes en marcha y igual a `HEAD`) y se borra antes de cada despliegue y de cada QA; production despliega la propia etiqueta `staging-verified-<versión>` | B | En CI: production de código sin marca → rechazo (también tras staging sin QA); local: `staging` con cambios sin commitear → rechazo | Obl. (CD) | 🟡 implementado en `run.sh` y probado en CI; residual: la marca es local (ADR-005) |
| T-34 | Pipeline CI/CD | E / I | Workflow en un PR que intenta ejecutar código fuera de los runners de GitHub, robar el `GITHUB_TOKEN` o inyectar scripts (CA-16) | B | M | B | No existe runner propio (ADR-005); RS-18f, RS-18g | B | `check-workflow-runners.sh`, `zizmor`, `actionlint` | Obl. (CD) | ✅ riesgo de root en el host eliminado con ADR-005 (antes ⚪ aceptado con el runner propio) |
| T-35 | APIs / entrega | T / D | La simulación de fallos (RF-27) queda activa en production: cualquier llamada dispara 503, 404 sin código, enums inválidos o respuestas de 3 s, y los pedidos se rechazan o van a la DLT sin motivo real | B | A | M | Desactivada por defecto; solo acepta `true`/`false`; `deploy.sh production` exporta `FAULT_INJECTION_ENABLED=false` (gana sobre `.env`) y, tras el despliegue, inspecciona los contenedores en marcha (`products-api` y `clients-api`; una variable ausente cuenta como apagada) y hace *rollback* si alguno no es `false`. En dev y staging, la suite QA `e2e/` (`./run.sh e2e`) verifica que el comportamiento de `PRD-FAIL-503` (`products-api`) y `CLI-FAIL-429` (`clients-api`) coincide con el estado configurado (los dos servicios deben tener el mismo valor, si no `run.sh e2e` falla); QA no se ejecuta contra production | B | `faults_test.go`, `config_test.go`, compuerta de `deploy.sh` y suite QA `e2e/` verificadas con las imágenes reales | Obl. | ✅ `products-api` · ✅ `clients-api` (`faults.e2e-spec.ts`, `config.spec.ts`, `fault-injection-warning.spec.ts` y `WARN` al arrancar; usa la misma variable con un *parser* estricto); residual: la compuerta lee la configuración de TODOS los contenedores (solo `false` exacto o variable ausente), no el comportamiento, y si tras el *rollback* sigue activa, `deploy.sh` detiene el servicio |
| T-36 | Herramientas QA | T / E | La suite QA es otra superficie de cadena de suministro: dependencias npm con *scripts* de instalación, imagen de un registro público con el mismo nombre que la local, o el perfil `qa` activado por accidente en un despliegue (también con `COMPOSE_PROFILES`), y tests contra production | M | M | M | Versiones exactas y *lockfile* con `npm ci --omit=dev --ignore-scripts`; imagen sin herramientas de lint y como usuario no root; `pull_policy: never` en `qa-e2e` y en nuestras imágenes (las fijadas por *digest* las descarga `deploy.sh` explícitamente); `deploy.sh` vacía `COMPOSE_PROFILES` y se niega si `qa-e2e` está en el modelo; `check-container-policy.sh` lo comprueba; `.dockerignore` con lista de permitidos; `run.sh e2e` rechaza production; Dependabot y osv-scanner cubren `e2e/` | B | `check-container-policy.sh`, `scripts/test-fault-gate.sh`, CI (`e2e suite`, hadolint, osv-scanner) | Obl. | ✅ |

### 7.4 Riesgos aceptados

| Riesgo | Motivo | Responsable | Revisión |
|---|---|---|---|
| Sin autenticación ni TLS entre componentes en local (T-01, T-10, T-13, T-15, T-22, T-23) | Entorno local de simulación; red segmentada y límite de confianza documentado | Tech Lead | Antes de cualquier despliegue fuera de la máquina local (**no** cuenta para la definición de terminado productiva) |
| El precio unitario viene del productor y no se contrasta con un catálogo de precios (T-02, CA-01) | El enunciado no define una fuente de precios; `products-api` no expone precios | Tech Lead + dueño de negocio | En la defensa de la prueba; si negocio exige integridad de precios, contrato de precios por mercado |
| Spring Boot 3.5 sin soporte *open source* desde el 2026-06-30 | Restricción del enunciado ([notas de implementación](implementation-notes.md#5-riesgos-residuales)) | Tech Lead | Al cerrar la prueba |
| La marca `staging-verified-<versión>` es local y se puede crear a mano (T-33, RS-18h) | Entrega local de una persona; quien accede a ese Docker ya controla los contenedores (ADR-005) | Tech Lead | Si aparece un entorno compartido: registro de imágenes con firma o atestación |

---

## 8. Entregables del enunciado (PDF §15–16)

| ID | Entregable | Evidencia | Estado |
|---|---|---|---|
| E-01 | Los tres servicios, configuración externalizada | Código + variables documentadas en el README | 🟡 (✅ esqueleto) |
| E-02 | Índices e inicialización idempotente de MongoDB | Inicializador + test (Anexo A de la propuesta) | 🟡 F3 |
| E-03 | Datos semilla y mecanismo de simulación de fallos | RF-24, RF-25, RF-27, T-35 | ✅ F1 (`products-api` y `clients-api`, con el control detectivo de T-35: compuerta de `deploy.sh` y suite QA `e2e/`) |
| E-04 | `docker-compose.yml` | ✅ | ✅ |
| E-05 | README: requisitos, ejecución, pruebas, evento de ejemplo, verificación de MongoDB y de la salida, variables, limitaciones | README | ✅ README: ejecución, pruebas, evento de ejemplo, verificación de MongoDB, salida y logs, variables, limitaciones |
| E-06 | Uso de herramientas de IA (PDF §16) | Sección del README | 🟡 sección «Uso de herramientas de IA» escrita; el autor debe confirmar el ejemplo de sugerencia descartada y su contenido |
| E-07 | `architecture-proposal.md`, `technical-leadership.md`, ADRs (≥ 2) | `docs/` | ✅ |
| E-08 | `implementation-notes.md` | `docs/` (registro vivo) | ✅ cierre de la fase 4 |
| E-09 | Historial de Git que muestra la evolución | Commits pequeños por fase | ✅ (continuo) |

---

## 9. Cómo se usa este documento

1. **Antes de una fase:** se filtran las filas 🟡 de esa fase; son los criterios de aceptación y las pruebas a escribir.
2. **En el PR:** la descripción enumera los identificadores que cubre (por ejemplo `RF-06, RS-01, T-04`). Cada fila
   pasa a ✅ con el nombre real de la prueba.
3. **En la revisión de seguridad:** se contrasta el diff con §7.3. Una amenaza nueva añade una fila `T-xx`.
4. **Definición de terminado de la prueba técnica:** ninguna fila de alcance **Obl.** en 🟡. Las ⚪ solo valen con
   motivo y responsable en §7.4.
5. **Definición de terminado productiva:** además, ninguna fila **Prod.** en ⚪ "local".
6. **Al cerrar:** las filas que sigan abiertas pasan a "Funcionalidades no terminadas" y "Riesgos residuales" de
   las [notas de implementación](implementation-notes.md).
