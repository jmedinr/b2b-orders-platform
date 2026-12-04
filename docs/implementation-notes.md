# Notas de implementación

Desviaciones respecto a [`architecture-proposal.md`](architecture-proposal.md), hallazgos que afectaron decisiones,
deuda, riesgos y siguiente paso. Solo lo relevante para evaluar; el detalle vive en el código y en los ADRs.

## 1. Diferencias entre la propuesta y la implementación

| Tema | Propuesta | Implementación | Motivo |
|---|---|---|---|
| Orden de fases | Servicios satélite primero, Compose al final | *Walking skeleton* desplegable antes de la Fase 1 | Los problemas de integración aparecen el primer día |
| Cliente HTTP | `RestClient` síncrono | Spring `RestClient` sobre `JdkClientHttpRequestFactory` (un intento intermedio usó `java.net.http` directo y se revirtió) | Hilos virtuales y sin redirecciones; el cuerpo se acota a 64 KiB |
| Puertos de enriquecimiento | `ClientCatalogPort` + `ProductCatalogPort`, paralelismo en `application` | Un `OrderEnrichmentPort`; paralelismo, semáforo de 8 y presupuesto de 10 s en `HttpEnrichmentAdapter` | `application` no conoce *executors*; cualquier fallo externo deja el pedido en `TECHNICAL_FAILURE` (sin decisiones parciales, ni siquiera con cliente `BLOCKED`) |
| Reintentos HTTP | Decorador `RetryingProductCatalog` | `ApiCaller` dentro del adaptador. Jitter ±25 % sobre 200 ms × 3^(n−1); `Retry-After` sustituye al backoff; el permiso del semáforo solo se retiene durante el intento; el primer fallo cancela las demás llamadas | Detalles no fijados por la propuesta |
| Estados HTTP transitorios | Lista de §5 | Lista cerrada (429, 500, 502, 503, 504, timeout, conexión); cualquier otro estado es definitivo (`ApiContract.TRANSIENT_STATUSES`). Alternativa descartada por ahora: tratar todo 5xx como transitorio, que reintentaría errores que no se recuperan solos (p. ej. 501) | La guía no clasifica estados HTTP |
| `SIMPLIFIED` | No definido en el enunciado | Misma tabla que `GENERAL` (`TaxPolicy`); solo `EXEMPT` es 0 % | Práctica fiscal: los regímenes simplificados del comprador no cambian el IVA/IGV cobrado |
| Validación | Sobre el modelo de dominio | `OrderDraft` sin tipar → `OrderValidator` → `Order`, con todas las violaciones (código y ruta, nunca el valor) | Un `Order` tipado no puede representar un mercado inválido |
| Contrato de entrada | Sin topes | Topes acordados en el esquema (`eventVersion` ≤ 2³¹−1, `quantity` ≤ 1 000 000, `unitPrice` ≤ 10⁹ con 2 decimales, patrones de `eventId`/`channel`); `max-payload-bytes` 262144 y `max.message.bytes` en los tópicos | Casos de abuso del modelo de amenazas |
| Lectura previa | Optimización | `ReceivedEventClassifier` (función pura): duplicado `PENDING` se republica sin llamadas; publicado, obsoleto y conflicto se devuelven sin llamadas; mismo evento tras `TECHNICAL_FAILURE` se reprocesa | La escritura condicional sigue siendo la garantía |
| `TECHNICAL_FAILURE` | Filtro propio | `saveTechnicalFailure` con resultados tipados (`Saved`, `AnnotatedExistingResult`, `Duplicate`, `Stale`, `VersionConflict`) | Ver §6 de la propuesta |
| Fallos transitorios | El clasificador de Kafka reconoce errores de Mongo | Cada adaptador traduce los suyos a `TransientInfrastructureException`; la traza viaja en `MessageTrace`, no por el MDC | El adaptador de Kafka no depende del de MongoDB |
| Commit de offsets | «Ack manual» en el encargo | `AckMode.RECORD`, sin `Acknowledgment`; `setCommitRecovered(true)` para la DLT | Es lo que describe la propuesta |
| `x-attempts` | «Intentos realizados» | Intentos de entrega de Kafka (`DeliveryAttempt`); los intentos HTTP quedan en logs (`EXTERNAL_RETRY`) | Un solo significado por cabecera |
| Documento | `trace.externalAttempts`; índices por `eventId`, estado y cliente | `externalAttempts` no se guarda; solo existe el índice parcial de `PENDING` (`OrderIndexes`) | YAGNI: un índice se añade con su consulta |
| Logs | `VALIDATED` como transición | Sin línea propia (`application` no usa *logger*); `DECIDED` sale por `DecisionObserver` | Núcleo sin infraestructura (ArchUnit) |
| Métricas | Doce métricas | Implementadas: `orders_processed_total`, `orders_duplicates_total`, `orders_dlt_total`, `order_processing_duration`, `orders_product_cache_requests_total`, `orders_publication_pending` (+ alertas); las demás del Anexo B no | Ver Anexo B |
| Caché de productos | Opcional | Caffeine tras `ProductCache`: clave producto+mercado, respuestas correctas y negativas definitivas (no encontrado, no vendido), nunca errores transitorios; TTL 60 s (`order-processor.cache.products.ttl`, `0s` la desactiva), 10 000 entradas | Un cambio de catálogo se ve obsoleto como máximo un TTL |
| `GET /orders/{orderId}` | Opcional | Implementado; contrato escrito a mano en `contracts/openapi/order-processor.yaml`; errores RFC 9457; cabeceras de seguridad | springdoc añadiría un árbol de dependencias para un endpoint |
| OpenAPI | Export al arrancar | `./run.sh openapi` y una prueba de deriva | Sin escritura de archivos en el binario |
| Cobertura | — | JaCoCo ≥ 90 % (líneas y ramas) en `order-processor`; umbral del 90 % también en Go y NestJS | Exigido |
| Entrega | Trunk-based; CD | CI en runners de GitHub; entrega local con `./run.sh staging` / `production`; QA aparte (`./run.sh e2e`, `./run.sh load`) | [ADR-005](adr/005-simplified-local-delivery.md) |
| Fixtures HTTP | `contracts/examples/http/` | No existe; los stubs WireMock están en `HttpTestData` | Pendiente (`contracts/README.md`) |
| `./run.sh test` | — | Omite las `*IT` de `order-processor` (`-DskipITs`): Testcontainers necesita un daemon de Docker; se ejecutan con `./mvnw verify` y en CI | Montar el socket equivale a root |

**Diseños eliminados** (detalle en ADR-004 y ADR-005): runner propio y GHCR · marcas `staging-verified-*` y promoción por árbol · *rollback* automático y compuerta de simulación de fallos en `deploy.sh`.

## 2. Hallazgos que cambiaron decisiones

| Hallazgo | Consecuencia |
|---|---|
| `oasdiff breaking` devuelve 0 aunque detecte roturas, salvo con `--fail-on ERR` | CI usa `--fail-on ERR` y casos canario (ADR-003) |
| Huma escribe los errores del handler tal cual y valida con 422 | `huma.NewError` se reemplaza (422 → 400) y un transformador completa `correlationId`, `instance` y `timestamp` |
| Huma exige Go 1.26.10 | La directiva `go` sube a 1.26.10; la imagen construye con 1.27.4 |
| Spring Initializr ya no ofrece Boot 3.x | `pom.xml` escrito a mano con el *parent* 3.5.16 |
| Esquemas de log distintos en cada servicio | Esquema JSON común (`timestamp`, `level`, `service`, `message`); Spring emite nanosegundos, Go y NestJS milisegundos (aceptado) |
| `GET /health` debe ser *liveness* | En Spring se desactivan los indicadores por defecto; la *readiness*, si hace falta, va en un grupo propio |
| Jackson convierte números y booleanos a `String` | `CoercionConfig` con `Fail`: `"eventId": 123` es `VALIDATION_ERROR` |
| Spring Kafka envuelve las excepciones del listener | El *recoverer* desenvuelve la causa antes de clasificar y de rellenar `x-error-reason` |
| Kafka y la imagen `distroless` de Go sin shell ni `curl` | Sonda TCP en Kafka; subcomando `healthcheck` en `products-api` |
| El *healthcheck* de Kafka con JVM propia dejaba el broker al 100 % de CPU | Sonda TCP y comprobación de protocolo una sola vez en `kafka-init` |
| NestJS no distingue ruta inexistente de método no permitido | 404 `REQUEST_REJECTED` (Huma responde 405); equivalente para los consumidores |
| El filtro de NestJS repetía datos del cliente en `instance` y en errores | `instance` se reconstruye con caracteres seguros; detalles genéricos fijos |
| Un 404 sin cuerpo del contrato no es «no existe» | Es error definitivo (ver §5 de la propuesta); probado con WireMock |
| Un test de 404 sin cuerpo fallaba por arranque en frío de la JVM | Se calienta el cliente en `@BeforeAll`; en producción un arranque en frío cuenta como intento (acotado a 3 y al presupuesto) |
| El presupuesto de 10 s se superaba hasta `read + connect` | Cada intento espera `min(read + connect, presupuesto restante)` |
| Un `PENDING` reciente es normal (milisegundos) | El gauge cuenta solo los de más de 60 s; `NaN` con su propia alerta si MongoDB no responde |
| Avisos en `lz4-java`, `snappy-java`, `commons-compress` y `commons-lang3` (transitivas) | `dependencyManagement` fija versiones corregidas, sin excepciones en `osv-scanner.toml` |
| El permiso del semáforo de 8 llamadas se liberaba al devolver `send`, aun tras un timeout con solo `cancel(true)`: un reintento u otro producto lo tomaba con el intercambio HTTP aún en vuelo (pico observado: 9) | `ApiCaller` libera el permiso en el `finally` de la propia tarea del intercambio (tras cerrar la conexión); garantía "peticiones cliente en vuelo ≤ 8", con test de regresión `ApiCallerPermitTest` |

## 3. Deuda técnica consciente

| Deuda | Cómo se pagaría |
|---|---|
| Imágenes (base, `apache/kafka`, `mongo`, herramientas de CI) fijadas por versión exacta, no por *digest* | `@sha256` con Dependabot o Renovate; `trivy image` en CI |
| Imágenes de runtime con shell (`node:22-alpine`, JRE Alpine) | *Distroless* o JRE recortado con `jlink` |
| `/prometheus` comparte puerto con el tráfico y no tiene autenticación (no lleva ids de pedidos ni clientes) | `management.server.port` aparte, sin publicar |
| Kafka y MongoDB sin autenticación; el límite de confianza es la red `data` (`internal: true`) | ACL, TLS y secretos en un entorno real (RS-15) |
| Dependabot no actualiza los `FROM ${ARG}` ni las imágenes de herramientas de `ci.yml` | `FROM` literales con *digest* o Renovate |
| Excepciones en `osv-scanner.toml`: `glob` y `minimatch` (solo herramientas de desarrollo y QA) hasta 2027-01-02; `spring-webmvc` 6.2.x sin corrección en 3.x hasta 2027-03-01 (ADR-006) | Actualizar o migrar a Boot 4; al vencer, el CI falla y obliga a reevaluar |
| `./run.sh test` reutiliza cachés de Go y Maven entre checkouts | `docker volume rm b2b-orders-go-cache b2b-orders-m2` tras probar código ajeno |
| Los errores de configuración muestran el valor recibido | No repetir valores sensibles al añadir URIs con credenciales |

## 4. Funcionalidades no terminadas

| Pendiente | Motivo | Siguiente paso |
|---|---|---|
| *Relay* de `PENDING` y herramienta de *replay* de la DLT | Opcionales; la re-entrega ya recupera y el gauge hace visible el caso | Relay que republique `PENDING` antiguos |
| Cliente Flutter | Opcional; se priorizó el alcance obligatorio y la guía advierte que una extensión superficial no suma | `GET /orders/{orderId}` ya disponible; diseño previsto en el [README](../README.md#extensión-flutter-por-qué-no-y-cómo-se-haría) |
| E2E con MongoDB detenido (RF-21) y con el proceso muerto entre persistir y publicar (RNF-02); E2E de *replay* de un TF y de v1 → v2 | La reanudación `PENDING` y el reintento sin límite se prueban a nivel de repositorio y de `KafkaAdaptersIT` | `docker pause` sobre el contenedor de Testcontainers y un proceso hijo con `kill -9`; ampliar `OrderFailuresE2EIT` |
| Métricas del Anexo B no implementadas y alerta de *lag* o de tasa de DLT | Opcionales | Contadores de reintentos y *lag* extremo a extremo; regla por tasa de DLT |
| Fixtures HTTP compartidas (`contracts/examples/http/`) validadas en CI | Los stubs están en el test | Extraerlas y validarlas contra la OpenAPI |

## 5. Riesgos residuales

| Riesgo | Mitigación actual |
|---|---|
| **Spring Boot 3.5 sin soporte *open source* desde 2026-06-30** (endoflife.date) | El enunciado exige Boot 3.x; último parche (3.5.16). En producción: soporte comercial o migración a Boot 4 |
| Partición bloqueada por MongoDB o Kafka sin alerta automática de *lag* | El gauge de `PENDING` y los logs de reintento; el bloqueo conserva el orden y se recupera solo |
| Sin ramas protegidas mientras el repositorio sea privado: un push directo se salta el CI | Disciplina; al hacerlo público se protegen `release` y `main` con el check `ci` (README) |
| ADR-006 dice que `order-processor` «solo sirve `health`»; sirve también `prometheus` | La excepción de `spring-webmvc` sigue válida (sin SSE ni XSLT); releer al migrar a Boot 4 |
| El gauge consulta MongoDB en cada *scrape* (tope de 2 s) | Usa el índice parcial de `PENDING`; un *scrape* muy frecuente suma carga |
| `TopicProvisioningIT` tarda ~3 minutos; `verify` completo ronda 5 en CI | Aceptado |

## 6. Siguiente cambio con más tiempo

1. E2E de MongoDB caído, proceso muerto y *replay* (sección 4).
2. Métricas y alertas restantes del Anexo B (reintentos, *lag*, tasa de DLT) y puerto de gestión separado.
3. *Relay* de `PENDING` y fixtures HTTP compartidas.
