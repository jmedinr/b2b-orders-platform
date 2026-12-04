# Contratos de la plataforma

Fuente única de verdad de los contratos entre componentes. Se acuerdan **antes** de programar, cada uno tiene
un propietario y cualquier cambio pasa por PR con aprobación del propietario y de sus consumidores.

| Contrato | Tipo | Propietario | Consumidores | Archivo |
|---|---|---|---|---|
| `orders.created.v1` | Evento Kafka | Productor de pedidos (fuera de alcance) | `order-processor` | [`events/orders.created.v1.schema.json`](events/orders.created.v1.schema.json) |
| `orders.processed.v1` | Evento Kafka | `order-processor` | Sistemas aguas abajo | [`events/orders.processed.v1.schema.json`](events/orders.processed.v1.schema.json) |
| `orders.processing.dlt` | Evento Kafka | `order-processor` | Operación / soporte | [Sección DLT](#ordersprocessingdlt) |
| Products API | HTTP | `products-api` | `order-processor` | [`openapi/products-api.yaml`](openapi/products-api.yaml) |
| Clients API | HTTP | `clients-api` | `order-processor` | [`openapi/clients-api.yaml`](openapi/clients-api.yaml) |
| Order Processor API (`GET /orders/{orderId}`) | HTTP, solo lectura | `order-processor` | Operación y clientes internos | [`openapi/order-processor.yaml`](openapi/order-processor.yaml) |
| Error HTTP | Estándar transversal | Tech Lead | Todos | [`openapi/common/problem.yaml`](openapi/common/problem.yaml) |

Ejemplos válidos e inválidos en [`examples/`](examples/). Todo ejemplo `*.valid.json`, `*.approved.json` y
`*.rejected.json` debe validar contra su esquema; los `*.invalid-*.json` deben fallar.

**Estado de las fixtures HTTP:** hoy no existe `examples/http/`. Los stubs de WireMock de `order-processor` viven en
`order-processor/src/test/java/com/b2b/orders/infrastructure/http/HttpTestData.java` y siguen la forma de las
especificaciones OpenAPI. Trabajo futuro: extraerlos a `examples/http/<api>.<operación>.<caso>.json` (propiedad del
consumidor, con aprobación del proveedor en `CODEOWNERS`) y validarlos en CI contra la especificación vigente.

---

## Convenciones transversales

- **Errores HTTP:** RFC 9457, `Content-Type: application/problem+json`, con `code`, `correlationId` y `timestamp`.
  Los consumidores deciden por `code` y `status`, nunca por `title` o `detail`.
- **Correlación:** `X-Correlation-Id` se propaga y se devuelve en la respuesta. `order-processor` envía el `eventId`
  del evento entrante como `X-Correlation-Id` y el `orderId` como `X-Order-Id`.
- **Tolerancia:** los consumidores ignoran campos desconocidos. **Excepción:** un valor de enum desconocido en un
  campo que decide el resultado (`taxCategory`, `taxRegime`, `status` de cliente o producto, `segment`) es un error
  definitivo, no se "adivina".
- **Identificadores:** `orderId`, `clientId` y `productId` cumplen `^[A-Za-z0-9_-]{1,64}$` en todos los contratos.
- **Montos:** números JSON con 2 decimales; se parsean como decimal (`BigDecimal`), nunca como `double`.
- **Fechas:** ISO-8601 en UTC.

## Códigos de error y clasificación para el consumidor

| HTTP | `code` | Significado | Cómo lo trata `order-processor` |
|---|---|---|---|
| 400 | `INVALID_PARAMETER` | Parámetro inválido | Definitivo → `TECHNICAL_FAILURE` + DLT (indica un bug de integración) |
| 404 | `PRODUCT_NOT_FOUND` | El producto no existe | Rechazo de negocio → `REJECTED` |
| 404 | `PRODUCT_NOT_AVAILABLE_IN_MARKET` | Existe pero no se vende en ese mercado | Rechazo de negocio → `REJECTED` |
| 404 | `CLIENT_NOT_FOUND` | El cliente no existe | Rechazo de negocio → `REJECTED` |
| 404 | *(otro o sin cuerpo)* | Ruta inexistente, *gateway*, despliegue erróneo | Definitivo → `TECHNICAL_FAILURE` + DLT |
| 429 | `RATE_LIMITED` | Límite temporal | Reintentable; espera `Retry-After` recortado a 2 s |
| 500 / 502 / 504 | `INTERNAL_ERROR` / — / — | Fallo transitorio | Reintentable |
| 503 | `SERVICE_UNAVAILABLE` | No disponible temporalmente | Reintentable; espera `Retry-After` recortado a 2 s |
| — | — | Timeout o conexión rechazada | Reintentable |
| 401 / 403 | — | Autenticación o autorización | Definitivo → `TECHNICAL_FAILURE` + DLT |
| otro 4xx | `REQUEST_REJECTED` | El framework rechazó la petición por un motivo que no es un parámetro (conserva su estado real; hoy ninguna operación GET lo produce) | Definitivo → `TECHNICAL_FAILURE` + DLT |

Reintentos: 3 intentos en total, backoff exponencial con jitter (≈200 ms, ≈600 ms), dentro de un presupuesto de
10 s por pedido. Al agotarse: `TECHNICAL_FAILURE` + DLT `EXTERNAL_TRANSIENT_EXHAUSTED`.

---

## `orders.created.v1`

- **Clave:** `orderId` (el enunciado la recomienda; se acuerda con el productor). Clave no nula distinta de
  `orderId` → `VALIDATION_ERROR`. Clave nula → se acepta con advertencia y métrica.
- **Obligatorios:** `eventId`, `eventVersion`, `orderId`, `market`, `currency`, `clientId`, `items` (1 a 100).
- **Topes acordados con el dueño del contrato** (2026-12-02):

  | Campo | Regla |
  |---|---|
  | `eventVersion` | 1 a 2³¹−1 |
  | `quantity` | 1 a 1 000 000 |
  | `unitPrice` | 0 a 10⁹, con 2 decimales como máximo |
  | `eventId` | Mismo patrón que los demás identificadores |
  | `channel` | `^[A-Za-z0-9_-]{1,32}$` |

  Son más estrictos que la primera versión del contrato, igual que lo fue hacer obligatorio `eventVersion`. Se
  publican en el esquema antes de que el consumidor los aplique.
  Ver [modelo de amenazas](../docs/requirements-and-threat-model.md) (RS-03b, CA-02, CA-17, CA-20, CA-24).
- **Reglas que JSON Schema no expresa** y valida el consumidor:
  - `productId` único dentro de `items`;
  - clave del mensaje = `orderId` cuando no es nula;
  - `unitPrice` con 2 decimales como máximo **sobre el valor** (`82.000` es válido; `0.004` no): `multipleOf` con
    flotantes binarios no es fiable entre validadores. `-0.0` se normaliza a 0.
    La notación exponencial (`3.55e1`) se acepta si el valor cumple los topes.
- **Semántica de versión:** mismo `eventId` = re-entrega; versión mayor = revisión completa; misma versión con otro
  `eventId` = violación del contrato (DLT `VERSION_CONFLICT`).

## `orders.processed.v1`

- **Clave:** `orderId`. Solo `APPROVED` y `REJECTED`.
- **Entrega *at-least-once*:** una republicación lleva el **mismo** `eventId`; los consumidores deduplican por `eventId`.
- `eventVersion` refleja la versión del pedido de origen, para que los consumidores descarten resultados obsoletos.
- `totals` está presente en `APPROVED` y es siempre `null` en `REJECTED`: un pedido rechazado no se calcula.
- Si fallan varias reglas, `reason.code` es la de mayor prioridad: `CLIENT_NOT_FOUND` > `CLIENT_BLOCKED` >
  `CLIENT_MARKET_MISMATCH` > `PRODUCT_NOT_FOUND` > `PRODUCT_NOT_AVAILABLE_IN_MARKET` > `PRODUCT_DISCONTINUED`;
  `reason.productIds` lista todos los productos que fallan esa regla.
- Los consumidores deben tolerar valores nuevos de `reason.code` (tratarlos como rechazo genérico).

## `orders.processing.dlt`

Mensajes que `order-processor` no pudo procesar. **Payload:** los bytes originales del mensaje, sin modificar.
**Clave:** `orderId` si pudo extraerse; si no, la clave original.

| Header | Obligatorio | Contenido |
|---|---|---|
| `x-original-topic` | Sí | Tópico de origen |
| `x-original-partition` | Sí | Partición de origen |
| `x-original-offset` | Sí | Offset de origen |
| `x-order-id` | Si se pudo obtener | `orderId` |
| `x-event-id` | Si se pudo obtener | `eventId` |
| `x-error-category` | Sí | `VALIDATION_ERROR` \| `VERSION_CONFLICT` \| `EXTERNAL_TRANSIENT_EXHAUSTED` \| `EXTERNAL_DEFINITIVE_ERROR` \| `UNEXPECTED_ERROR` |
| `x-error-reason` | Sí | Causa resumida (≤ 512 caracteres), sin *stack trace*, secretos ni datos personales |
| `x-attempts` | Sí | Intentos de **entrega del mensaje** por Kafka (cabecera `kafka_deliveryAttempt` del contenedor; 1 si falta o es inválida). Los intentos HTTP a las APIs internas no se cuentan aquí: quedan en los logs (`EXTERNAL_RETRY`) |
| `x-failed-at` | Sí | ISO-8601 UTC |
| `x-component` | Sí | `order-processor` |
| `x-correlation-id` | Sí | Para cruzar con logs |

Un mensaje de más de 256 KiB (`max.message.bytes` de `orders.created.v1`; el consumidor lo comprueba antes de parsear) va a la DLT como `VALIDATION_ERROR` con `x-error-reason = PAYLOAD_TOO_LARGE`; la DLT admite hasta 512 KiB para que quepan el original y las cabeceras.

Todas las categorías, incluida `UNEXPECTED_ERROR`, se escriben con el mismo publicador propio. No se usa el
recoverer por defecto de Spring Kafka, que añadiría cabeceras `kafka_dlt-*` con el *stack trace*.

Los errores **transitorios** de persistencia y de publicación **no** van a la DLT: bloquean la partición y se
reintentan hasta que la infraestructura se recupera. Los errores permanentes de infraestructura sí van, como
`UNEXPECTED_ERROR` (ver [ADR-002](../docs/adr/002-persistence-publication-consistency.md)).

---

## Evolución y versionado

| Cambio | ¿Compatible? | Cómo se hace |
|---|---|---|
| Agregar campo opcional | Sí | Misma versión |
| Agregar endpoint | Sí | Misma versión |
| Agregar valor a un enum que decide el resultado | Sin nueva versión, **con coordinación** | Primero se despliega el consumidor que lo soporta; después el proveedor lo emite |
| Agregar valor a `reason.code` de la salida | Sí | Los consumidores deben tolerarlo |
| Eliminar o renombrar campo, cambiar tipo o semántica | **No** | Nueva versión en paralelo (`/v2/...`, `orders.created.v2`) |
| Volver obligatorio un campo opcional | **No** (para productores) | Nueva versión |

*Expand and contract*: (1) el productor publica la nueva versión junto a la anterior; (2) los consumidores migran y
validan en CI; (3) con uso en cero durante el periodo acordado, se retira la versión vieja.

## OpenAPI: generada desde el código

Las especificaciones de `openapi/` se escribieron a mano para acordarlas antes de programar. Hoy `products-api` y
`clients-api` **generan su especificación desde el código** ([ADR-003](../docs/adr/003-openapi-generation-and-drift.md));
`order-processor.yaml` se mantiene a mano y lo valida `OrderProcessorApiContractTest` contra las respuestas reales:

- **Local:** `./run.sh openapi` regenera las especificaciones desde el código. No se editan a mano.
  - `products-api.yaml`: **generada** desde los tipos de Huma (Fase 1). Una prueba del servicio falla si difiere
    del código.
  - `clients-api.yaml`: **generada** desde los DTOs y decoradores de NestJS (`@nestjs/swagger`, formato 3.1.0). Una
    prueba del servicio falla si difiere del código, y otra valida las respuestas reales contra ella.
    `./run.sh openapi` ya no se limita a `products-api`: exporta también esta (`npm run openapi:export`).
- **Revisión:** el cambio aparece en `git diff` y requiere la aprobación del propietario y del consumidor.
- **Excepción:** `common/problem.yaml` sigue escrito a mano, porque es el estándar transversal contra el que se
  validan los errores de todos los servicios.

## Validación en CI

0. Deriva: la OpenAPI regenerada debe ser idéntica a la commiteada.
1. Lint de OpenAPI y validación de los JSON Schema.
2. Los ejemplos validan (o fallan, si son `invalid`) contra su esquema.
3. Detección de cambios incompatibles contra la rama destino del PR (`release` o `main`):
   - OpenAPI (`scripts/check-openapi-breaking.sh`, ejecutable también en local con solo Docker):
     `oasdiff breaking <base> <revisión> --fail-on ERR` (sin `--fail-on` devuelve 0 aunque haya roturas),
     más dos casos canario en `canaries/openapi/` con roturas conocidas que deben detectarse (una solo existe en
     sintaxis 3.1). Un canario solo cuenta como detectado si `oasdiff` informa una regla de compatibilidad, y borrar
     una especificación entera también falla.
   - Eventos: los ejemplos de versiones previas deben seguir validando.
4. Proveedores:
   - `products-api` valida sus errores contra `common/problem.yaml`.
   - `clients-api` valida sus respuestas reales contra su especificación generada.
   - `order-processor` valida sus respuestas reales contra `openapi/order-processor.yaml`.
5. Consumidor: **pendiente** (trabajo futuro): validar en CI las fixtures de los stubs WireMock contra la especificación
   vigente; hoy los stubs están en `HttpTestData.java` y no se validan automáticamente.
