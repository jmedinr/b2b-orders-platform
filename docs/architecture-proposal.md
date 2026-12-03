# Propuesta de arquitectura — Plataforma confiable de pedidos B2B

> Documento escrito **antes** de iniciar la implementación (2026-12-01).
> Las diferencias entre esta propuesta y lo finalmente construido se registran en
> [`implementation-notes.md`](implementation-notes.md). Decisiones clave: [ADR-001](adr/001-concurrency-model.md),
> [ADR-002](adr/002-persistence-publication-consistency.md), [ADR-003](adr/003-openapi-generation-and-drift.md).
> Patrones de arquitectura y de diseño aplicados (y descartados): [Anexo C](#anexo-c--patrones-de-arquitectura-y-de-diseño).
> Requisitos funcionales y no funcionales, casos de uso y de abuso, requisitos de seguridad y matriz de amenazas
> STRIDE, con trazabilidad a las pruebas: [`requirements-and-threat-model.md`](requirements-and-threat-model.md).

---

## 1. Entendimiento del problema

Distribuidores de MX, CO y PE envían pedidos que llegan como eventos a Kafka (`orders.created.v1`).
`order-processor` debe, para cada evento:

1. validar el contrato de entrada;
2. enriquecerlo con datos del cliente (`clients-api`, NestJS) y de cada producto (`products-api`, Go);
3. decidir elegibilidad y calcular importes (descuento mayorista, impuestos por mercado y régimen) con precisión decimal;
4. persistir el resultado en MongoDB (`APPROVED`, `REJECTED` o `TECHNICAL_FAILURE`);
5. publicar el resultado en `orders.processed.v1`, o enviar el mensaje a `orders.processing.dlt` cuando no puede procesarse.

El cálculo es la parte sencilla. **El reto real es la corrección bajo condiciones adversas**:

- Kafka entrega *at-least-once*, así que llegarán duplicados y versiones desordenadas.
- No existe una transacción entre MongoDB y Kafka; un proceso puede morir entre ambas escrituras.
- Las dependencias HTTP fallan de forma parcial, transitoria o definitiva.
- Tres stacks y tres equipos deben evolucionar sin romper contratos ni replicar abstracciones.

El diseño se juzga por cómo se comporta cuando algo falla, no por el happy path.

---

## 2. Supuestos

| # | Supuesto | Consecuencia en el diseño |
|---|---|---|
| S1 | Los productores publican con `key = orderId`. Kafka garantiza orden **por partición**, no global. | Los eventos de un pedido se procesan en secuencia en el caso normal. **No** se confía solo en eso: rebalanceos y consumidores "zombi" pueden solapar procesamiento, así que la garantía final está en MongoDB. |
| S2 | `eventVersion` es **obligatorio**, entero `≥ 1`. Es una extensión sobre las validaciones mínimas del enunciado y, como `orders.created.v1` pertenece al productor, se **acuerda con su dueño** (volver obligatorio un campo es un cambio incompatible para los productores). | Sin versión no se puede distinguir un evento nuevo de uno obsoleto. Un evento sin versión es error de validación. |
| S3 | Una `eventVersion` mayor representa una **revisión completa** del pedido (no un delta). | La nueva versión se reprocesa de cero y reemplaza el resultado anterior. Se publica un nuevo `orders.processed.v1`. |
| S4 | Dos eventos con el mismo `orderId` y `eventVersion` pero distinto `eventId` son una **violación del contrato del productor**. | Gana el primero que persiste. El segundo no modifica el estado y va a la DLT con categoría `VERSION_CONFLICT` para que sea visible. |
| S5 | El enunciado solo *recomienda* `key = orderId`; se acuerda con el equipo productor como parte del contrato. | Clave **no nula y distinta** de `orderId` → error de validación (rompería el orden por pedido). Clave **nula** → se acepta con log de advertencia y métrica `orders_null_key_total`: la corrección no depende del orden de Kafka sino de MongoDB. |
| S6 | Moneda única por pedido; `unitPrice` está expresado en esa moneda. | Los importes se calculan sin conversión. |
| S7 | Todos los importes se redondean a 2 decimales con `HALF_UP`, incluido COP. | Regla del enunciado, aplicada de forma uniforme. |
| S8 | Un producto existente pero no comercializado en el mercado del pedido se responde con `404 PRODUCT_NOT_AVAILABLE_IN_MARKET`. | Se trata como inexistente → rechazo de negocio con razón explícita. |
| S9 | `clients-api` y `products-api` son la fuente de verdad **en el momento de procesar**. | Se guarda un *snapshot* de los datos usados en el cálculo. Cambios posteriores en catálogo o cliente no reprocesan pedidos. |
| S10 | `REJECTED` es terminal para esa versión. | Reenviar el mismo evento no cambia el resultado. Para reintentar tras corregir datos, el productor emite una versión mayor. |
| S11 | `TECHNICAL_FAILURE` **no** es terminal. | El mismo evento puede reprocesarse (p. ej. *replay* desde la DLT) y sobrescribir ese estado. |
| S12 | `orders.processed.v1` solo transporta `APPROVED` y `REJECTED` (como pide el enunciado). | `TECHNICAL_FAILURE` se persiste y se notifica por la DLT, no por el tópico de resultados. |
| S13 | `occurredAt` es informativo; el orden lo define `eventVersion`. | Se usa para medir latencia extremo a extremo, no para decidir. |
| S14 | Red interna sin autenticación entre servicios en el entorno local. | En producción: mTLS o *service mesh* e identidad de servicio. Fuera de alcance. |
| S15 | Los servicios satélite usan datos semilla en memoria. | Repositorios detrás de interfaces; reemplazarlos por una base de datos no cambia handlers ni contratos. |
| S16 | Los datos semilla incluyen el cliente `CLI-99821` (MX, `WHOLESALE`, `GENERAL`) y los productos `PRD-001` y `PRD-008` como `STANDARD` en MX. | Con ellos, la entrada de ejemplo del enunciado produce exactamente las cifras de su ejemplo de salida, que se usan como *golden test*. |
| S17 | Si fallan varias reglas de elegibilidad, la razón es la de mayor prioridad: `CLIENT_NOT_FOUND` > `CLIENT_BLOCKED` > `CLIENT_MARKET_MISMATCH` > `PRODUCT_NOT_FOUND` > `PRODUCT_NOT_AVAILABLE_IN_MARKET` > `PRODUCT_DISCONTINUED`. | Resultado determinista. `productIds` lista todos los productos que fallan esa regla. Un pedido rechazado no se calcula: `totals = null`. |
| S18 | `quantity` debe ser entera: `24.0` se acepta (JSON Schema la considera entera) y `24.5` no. Máximo 100 ítems por pedido. | Contrato y consumidor validan lo mismo; el máximo acota las llamadas HTTP por pedido. |
| S19 | `orderId`, `clientId` y `productId` cumplen `^[A-Za-z0-9_-]{1,64}$`, igual en el evento y en las APIs. | Un identificador inválido es error de validación del evento (no se persiste), en lugar de un 400 de la API convertido en fallo técnico. |

---

## 3. Responsabilidades y límites de los componentes

```mermaid
flowchart LR
    P[Productor de pedidos<br/><i>fuera de alcance</i>] -->|orders.created.v1<br/>key=orderId| K1[(Kafka)]
    K1 --> OP[order-processor<br/>Java 21 · Spring Boot 3]
    OP -->|GET /clients/:id| CA[clients-api<br/>NestJS]
    OP -->|GET /products/:id?market| PA[products-api<br/>Go]
    OP -->|escritura condicional| M[(MongoDB<br/>orders)]
    OP -->|orders.processed.v1| K2[(Kafka)]
    OP -->|orders.processing.dlt| K3[(Kafka)]
```

| Componente | Es dueño de | Expone | Consume | **No** conoce |
|---|---|---|---|---|
| `order-processor` | Ciclo de vida del pedido, elegibilidad, cálculo, estado final, colección `orders`, contratos `orders.processed.v1` y DLT | (Opcional) `GET /orders/{orderId}` | `orders.created.v1`, ambas APIs | Cómo almacenan sus datos las APIs; reglas internas del catálogo |
| `products-api` | Catálogo por mercado: existencia, estado, `taxCategory` | `GET /products/{productId}?market=` | — | Pedidos, clientes, tasas de impuestos |
| `clients-api` | Identidad del distribuidor: estado, segmento, régimen fiscal, mercado | `GET /clients/{clientId}` | — | Productos, pedidos, cálculo de impuestos |

**Dependencias permitidas**

- `order-processor` → `products-api`, `clients-api`, MongoDB, Kafka.
- `products-api` y `clients-api` **no dependen de nada** (ni entre sí, ni de Kafka, ni de MongoDB).
- Ningún servicio lee la base de datos de otro. La colección `orders` es privada de `order-processor`.
- Las tasas de impuestos viven en el dominio de `order-processor`. `products-api` solo clasifica (`taxCategory`) y `clients-api` solo informa el régimen (`taxRegime`). La regla que combina ambos pertenece a quien calcula el pedido.

**Estándar compartido vs. decisión local**

| Debe ser estándar transversal (afecta integración u operación) | Puede decidir cada equipo |
|---|---|
| Contrato de error HTTP: RFC 9457 `application/problem+json` con `code`, `correlationId`, `timestamp` | Estructura interna de paquetes o módulos |
| Propagación de `X-Correlation-Id` y `X-Order-Id` | Librería de logging y de validación |
| Logs JSON con campos mínimos (`timestamp`, `level`, `service`, `correlationId`, `message`) | Framework web (o librería estándar) |
| `GET /health` con semántica *liveness* | Organización de tests y *fixtures* |
| Semántica de códigos HTTP: 404 = no existe; 429/5xx = transitorio; 400 = petición inválida | Manejo interno de concurrencia |
| Versionado de contratos y reglas de compatibilidad (§8) | Herramientas de lint y formato idiomáticas del lenguaje |

**Cómo se evita replicar abstracciones entre los tres servicios.** No se crea una "librería común" multi-lenguaje:
obligaría a mantener tres implementaciones sincronizadas y acoplaría los despliegues. Lo que se comparte son
**contratos y convenciones** (`contracts/`, este documento), no código. Cada servicio escribe sus propios modelos
y hace mapeos explícitos en sus bordes (*anti-corruption layer*). Dentro de cada servicio, una abstracción nueva
se introduce al tercer caso real, no por anticipación.

---

## 4. Capas, puertos y adaptadores

### order-processor (hexagonal)

```
order-processor/src/main/java/com/b2b/orders/
├── domain/                      # Java puro: sin Spring, Kafka, Mongo, HTTP ni DTOs externos
│   ├── model/                   # Order, OrderLine, Client, Product, Money, Market, Currency,
│   │                            # TaxCategory, TaxRegime, Segment, OrderStatus, RejectionReason
│   ├── pricing/                 # TaxPolicy (tabla mercado×categoría), DiscountPolicy, LinePricer, OrderPricer
│   ├── eligibility/             # EligibilityPolicy → Decision (aprobado | rechazado con razón)
│   └── validation/              # OrderValidator (reglas del contrato de entrada sobre el modelo)
├── application/
│   ├── port/in/                 # ProcessOrderUseCase
│   ├── port/out/                # ClientCatalogPort, ProductCatalogPort, OrderRepositoryPort,
│   │                            # ResultPublisherPort, DeadLetterPort, Clock/IdGenerator
│   └── service/                 # ProcessOrderService: orquestación, clasificación de resultados
└── infrastructure/
    ├── kafka/                   # OrderCreatedListener, mensajes externos, publishers, mapeos
    ├── http/                    # RestClient adapters, DTOs de las APIs, clasificador de errores, retry
    ├── persistence/             # OrderDocument, MongoOrderRepository (escritura condicional), índices
    └── config/                  # Beans, propiedades tipadas (@ConfigurationProperties), virtual threads
```

**Cuatro representaciones distintas, mapeos explícitos entre ellas:**

| Modelo | Vive en | Ejemplo |
|---|---|---|
| Mensaje externo (entrada/salida) | `infrastructure/kafka` | `OrderCreatedMessage`, `OrderProcessedMessage` |
| DTO de API externa | `infrastructure/http` | `ClientResponse`, `ProductResponse`, `ProblemDetail` |
| Dominio | `domain` | `Order`, `OrderLine`, `PricedLine`, `Decision` |
| Persistencia | `infrastructure/persistence` | `OrderDocument` (con `Decimal128`, `schemaVersion`) |

Una regla **ArchUnit** hace fallar el build si `domain` importa `org.springframework`, `org.apache.kafka`,
`org.bson`, `com.mongodb` o clases de `infrastructure`. La independencia del dominio pasa a ser un invariante
verificable, no una convención.

### products-api (Go)

```
products-api/
├── cmd/products-api/main.go       # wiring, config, servidor, apagado controlado
└── internal/
    ├── product/                   # Product, Market, Status, TaxCategory, errores de dominio, Service
    ├── storage/memory/            # Repository en memoria + datos semilla (≥10 productos, 3 mercados)
    └── httpapi/                   # operaciones Huma, middleware (correlación, recover, logging), problem+json
```

La interfaz `Repository` se declara **donde se consume** (`product`), como es idiomático en Go. El handler no
conoce el almacenamiento; el servicio no conoce HTTP.

El enrutamiento es el `ServeMux` estándar de Go 1.22, que ya soporta método y parámetros de ruta, así que un
framework web de propósito general (Gin, Echo) no aporta nada. Sobre él se adopta el **micro-framework Huma v2**
(adaptador `humago`) por una necesidad concreta, que la librería estándar no cubre: que los mismos tipos de Go
generen la OpenAPI, validen la entrada y produzcan la respuesta ([ADR-003](adr/003-openapi-generation-and-drift.md)).
El servidor, el *middleware* y la propagación de `context.Context` siguen siendo `net/http`; el servicio de dominio
no conoce Huma.

### clients-api (NestJS)

```
clients-api/src/
├── clients/
│   ├── clients.controller.ts      # transporte HTTP: parámetros, códigos de estado
│   ├── clients.service.ts         # aplicación: reglas de consulta, errores de dominio
│   ├── clients.repository.ts      # interfaz + token de inyección
│   ├── in-memory-clients.repository.ts  # implementación con datos semilla (≥6 clientes)
│   └── dto/                       # GetClientParamsDto, ClientResponseDto
├── common/                        # filtro global problem+json, middleware de correlación, logger
└── health/                        # healthcheck
```

El controller no contiene reglas ni datos. El repositorio se inyecta por token, así que cambiar a una base de
datos solo cambia el `provider` del módulo.

---

## 5. Flujo principal y flujos de error

### Flujo principal

```mermaid
sequenceDiagram
    participant K as Kafka (orders.created.v1)
    participant L as Listener
    participant U as ProcessOrderService
    participant C as clients-api
    participant P as products-api
    participant M as MongoDB
    participant O as Kafka (processed / dlt)

    K->>L: record (key=orderId, payload bytes)
    L->>U: parse + validate
    U->>M: lectura previa por _id (atajo, no garantía)
    par en paralelo (virtual threads)
        U->>C: GET /clients/{id}
    and
        U->>P: GET /products/{id}?market (≤ 8 concurrentes)
    end
    U->>U: dominio: elegibilidad + cálculo
    U->>M: escritura condicional atómica (publication=PENDING)
    U->>O: send(orders.processed.v1).get(timeout)
    U->>M: publication=PUBLISHED (solo si publication.eventId no cambió)
    L-->>K: commit del offset (al retornar sin excepción)
```

### Matriz de errores

| Categoría | Ejemplos | ¿Reintento? | Estado persistido | Salida |
|---|---|---|---|---|
| Validación | JSON inválido, campo obligatorio ausente, `items` vacío, `productId` repetido, `quantity` ≤ 0 o no entero, `unitPrice` < 0, mercado no soportado, moneda ≠ mercado, clave no nula ≠ `orderId`, identificador con caracteres no permitidos, más de 100 ítems | No | Ninguno (no es un pedido procesado) | DLT `VALIDATION_ERROR` |
| Conflicto de versión | Mismo `orderId` + `eventVersion`, distinto `eventId` | No | Sin cambios | DLT `VERSION_CONFLICT` |
| Duplicado / obsoleto | Mismo `eventId`; versión menor que la vigente | No | Sin cambios | Ninguna (log + métrica). Si el duplicado está `PENDING`, se republica |
| Rechazo de negocio | Cliente `BLOCKED`, producto `DISCONTINUED`, mercado del cliente ≠ mercado del pedido | No | `REJECTED` + `reason` | `orders.processed.v1` |
| Recurso inexistente | 404 **con cuerpo del contrato** (`CLIENT_NOT_FOUND`, `PRODUCT_NOT_FOUND`, `PRODUCT_NOT_AVAILABLE_IN_MARKET`) | No | `REJECTED` + `reason` | `orders.processed.v1` |
| Externo transitorio | 429, 500, 502, 503, 504, timeout, conexión rechazada, presupuesto por pedido vencido | Sí, hasta agotar intentos | `TECHNICAL_FAILURE` si se agotan | DLT `EXTERNAL_TRANSIENT_EXHAUSTED` |
| Externo definitivo | 400, 401, 403, 404 **sin** cuerpo del contrato, cuerpo ilegible, enum desconocido | No | `TECHNICAL_FAILURE` | DLT `EXTERNAL_DEFINITIVE_ERROR` |
| Persistencia transitoria | MongoDB no disponible, timeout, sin primario | Sí, **sin límite**, backoff máx. 30 s | — | Ninguna: la partición se bloquea y se alerta |
| Publicación transitoria | Kafka no confirma el envío (timeout, broker no disponible) | Sí, **sin límite**, backoff máx. 30 s | Queda `PENDING` | Ninguna: la partición se bloquea y se alerta |
| Inesperado o infraestructura permanente | Bug, `RecordTooLargeException`, error de serialización o autorización, `WriteError` de MongoDB distinto de E11000 | 3 intentos en total | Puede quedar `PENDING` (ver §7) | DLT `UNEXPECTED_ERROR` |

**Por qué un 404 sin cuerpo de contrato no es "inexistente".** Una URL mal configurada o un *gateway* también
devuelven 404. Si se interpretara como "el producto no existe", un error de despliegue rechazaría pedidos válidos
de forma masiva y silenciosa. Solo un 404 con `code` reconocido es una respuesta de negocio.

**Por qué persistencia y publicación no van a la DLT.** El mensaje es válido; el fallo es nuestra infraestructura.
Mandarlo a la DLT convertiría una caída de minutos en un *replay* manual masivo y rompería el orden por pedido.
Bloquear la partición conserva el orden y se recupera solo. Para evitar un bloqueo silencioso hay alerta por
*consumer lag* y por la métrica de reintentos de infraestructura.

**Respuesta parcial.** Si el cliente responde pero un producto agota sus reintentos, **todo** el pedido queda en
`TECHNICAL_FAILURE`. Nunca hay aprobación parcial. Esto vale con independencia del estado del cliente: un cliente `BLOCKED` con un producto en fallo también termina en `TECHNICAL_FAILURE`, porque el puerto de enriquecimiento (`OrderEnrichmentPort`) entrega cliente y productos juntos o falla. Las llamadas aún en curso se cancelan al cerrar el *executor*.

**Interrupción del proceso.** Ver la tabla de puntos de fallo en §7: en cualquier punto la recuperación ocurre por
re-entrega del mensaje, porque el offset solo se confirma al final.

### Timeouts, reintentos y presupuesto de tiempo

| Parámetro | Valor | Motivo |
|---|---|---|
| Connect timeout | 500 ms | Red interna; si no conecta rápido, no va a conectar |
| Read timeout | 1.5 s | Las APIs leen datos en memoria; 1.5 s ya es una anomalía |
| Intentos por llamada | 3 en total (1 + 2 reintentos) | Absorbe fallos breves sin multiplicar carga |
| Backoff | Exponencial, base 200 ms, ×3, con jitter aleatorio (≈200 ms, ≈600 ms) | Evita sincronizar reintentos (*thundering herd*) |
| `Retry-After` en 429/503 | Se respeta (segundos o fecha HTTP), recortado a 2 s | Un valor mayor no se espera completo: se esperan 2 s y el intento cuenta |
| Concurrencia por pedido | Máx. 8 llamadas simultáneas a `products-api` | Los virtual threads no limitan la concurrencia; sin límite, un pedido grande provoca sus propios 429 |
| Presupuesto por pedido (HTTP) | 10 s, como *deadline* duro | Sin él, `Retry-After` o varias olas del semáforo superarían cualquier estimación. Al vencer: transitorio agotado |
| MongoDB | `connectTimeoutMS` 2 s, `serverSelectionTimeoutMS` 3 s, `timeoutMS` 5 s por operación | Un MongoDB colgado no puede retener el hilo del consumidor |
| Productor Kafka | `request.timeout.ms` 5 s, `delivery.timeout.ms` 12 s, `send().get(15 s)` | `get` > `delivery.timeout.ms` para recibir el error real del productor y no un timeout propio |
| `max.poll.records` | 3 | Peor caso por registro ≈ 65 s: 10 s HTTP + 5 s lectura previa + 3 × (5 s escritura + 5 s relectura) por E11000 + 15 s Kafka (resultado o DLT) + 5 s marca `PUBLISHED`. 3 × 65 s = 195 s, por debajo de `max.poll.interval.ms` = 300 s; evita rebalanceos |
| Backoff del error handler | Exponencial, máx. 30 s entre intentos | Cada espera queda muy por debajo de `max.poll.interval.ms` |

Los reintentos HTTP ocurren **solo dentro del adaptador HTTP**. La re-entrega de Kafka se reserva para fallos de
infraestructura. Así no se multiplican capas de reintento (3 HTTP × N Kafka).

### Contenido de la DLT (`orders.processing.dlt`)

- **Payload:** los bytes originales del mensaje, sin modificar. El listener consume el valor como bytes y
  parsea él mismo, así que el original está disponible incluso si el JSON es inválido.
- **Clave:** `orderId` si pudo extraerse; si no, la clave original.
- **Headers:**

| Header | Contenido |
|---|---|
| `x-original-topic`, `x-original-partition`, `x-original-offset` | Ubicación exacta del mensaje original |
| `x-order-id`, `x-event-id` | Si pudieron obtenerse |
| `x-error-category` | `VALIDATION_ERROR`, `VERSION_CONFLICT`, `EXTERNAL_TRANSIENT_EXHAUSTED`, `EXTERNAL_DEFINITIVE_ERROR`, `UNEXPECTED_ERROR` |
| `x-error-reason` | Causa resumida, máximo 512 caracteres, sin *stack trace* ni datos personales |
| `x-attempts` | Intentos realizados |
| `x-failed-at` | Timestamp ISO-8601 UTC |
| `x-component` | `order-processor` |
| `x-correlation-id` | Para cruzar con los logs |

---

## 6. Estrategia de idempotencia y concurrencia

### Modelo de concurrencia (detalle en [ADR-001](adr/001-concurrency-model.md))

- **Entre pedidos:** paralelismo por partición. `concurrency` del listener = número de particiones. Dentro de una
  partición el procesamiento es secuencial, lo que preserva el orden por `orderId`.
- **Dentro de un pedido:** llamadas HTTP en paralelo sobre **virtual threads** (Java 21) con `RestClient` síncrono,
  limitadas por un semáforo. Código imperativo, fácil de depurar y de correlacionar en logs.

### Idempotencia: un documento por pedido + escritura condicional atómica

La garantía **no** se apoya en "leer y luego guardar". Se apoya en dos mecanismos de MongoDB:

1. **Unicidad:** `_id = orderId`. Es imposible que existan dos documentos para el mismo pedido.
2. **Escritura condicional atómica** (`replaceOne` con `upsert`). Es un reemplazo completo para no dejar campos
   residuales de la versión anterior:

```js
filter: {
  _id: orderId,
  $or: [
    { eventVersion: { $lt: v } },                                        // versión más nueva
    { eventVersion: v, eventId: eId, status: "TECHNICAL_FAILURE" }       // reproceso de un fallo técnico
  ]
}
replacement: { _id: orderId, ...documento completo,
               publication: { status: "PENDING", eventId: outEventId, payload: outEvent } }
options: { upsert: true }            // writeConcern: majority (§7)
```

- Si el documento no existe, el `upsert` lo crea.
- Si existe y cumple el filtro, se reemplaza de forma atómica.
- Si existe y **no** cumple el filtro, el `upsert` intenta insertar el mismo `_id` y MongoDB lanza
  `DuplicateKeyException` (E11000).

**E11000 no siempre significa "ya hay algo igual o más nuevo".** Si dos *upserts* compiten por un pedido que aún no
existe (por ejemplo, un consumidor zombi con v1 y el nuevo dueño de la partición con v2), uno recibe E11000 aunque
el documento ganador sea **más viejo**. MongoDB no reintenta este caso por su cuenta, porque el filtro no es una
igualdad pura sobre `_id`. Por eso, tras E11000:

1. Se relee el documento vigente desde el primario.
2. Si **ahora cumple** el predicado (`current.eventVersion < v`, o mismo `eventId` en `TECHNICAL_FAILURE`), se
   reintenta la escritura condicional. Es un bucle acotado a 3 vueltas: cada vuelta implica que otro escritor avanzó.
   Si se agotan, se lanza una excepción **transitoria**: la re-entrega lo resuelve cuando baje la contención. Este
   bucle aplica a resultados `APPROVED` o `REJECTED`; un `TECHNICAL_FAILURE` usa su propio filtro (ver más abajo).
3. Si no lo cumple, se **clasifica** con la tabla siguiente. La lectura sirve para clasificar, nunca para decidir
   si escribir.

### Comportamiento en los tres casos del enunciado

| Caso | Detección (tras E11000 y relectura) | Resultado |
|---|---|---|
| 1. Mismo `eventId` repetido (secuencial o simultáneo) | `current.eventId == eventId` y `status ≠ TECHNICAL_FAILURE` | No hay segundo efecto de negocio. Si el documento sigue `PENDING`, se republica el **mismo** evento de salida. Commit. |
| 2. Distinto `eventId`, mismo `orderId` y `eventVersion` | Misma versión, otro `eventId` | El primero que escribió gana; el estado no cambia. El segundo va a la DLT `VERSION_CONFLICT`. Commit. |
| 3. Versión menor después de una mayor | `current.eventVersion > v` | Se descarta como obsoleto (log `STALE` + métrica). Nunca sobrescribe. Commit. |
| Inserción simultánea ganada por una versión menor | `current.eventVersion < v` | Se reintenta la escritura (paso 2). |

### Fallo técnico de una versión nueva sobre un resultado ya publicado

Si v1 quedó `APPROVED` o `REJECTED` y publicado, y v2 termina en `TECHNICAL_FAILURE`, **no** se reemplaza el
documento. Los consumidores solo conocen el resultado de v1 (los fallos técnicos no se publican, S12); borrar su
*snapshot* haría divergir la fuente de verdad de lo publicado. En su lugar:

- El documento conserva su `status`, `eventVersion` y `publication`.
- Se registra `lastTechnicalFailure: { eventId, eventVersion, reason, failedAt }`.
- El mensaje va a la DLT.

Como `eventVersion` sigue en v1, un *replay* de v2 vuelve a cumplir el filtro `$lt` y se procesa con normalidad.

La garantía es atómica: la ruta de `TECHNICAL_FAILURE` **no** usa el filtro genérico (que dejaría a un fallo de v2
reemplazar un `APPROVED` de v1), sino uno propio que solo puede pisar otro fallo técnico:

```js
// Paso 1: persistir TF solo si no existe documento o el vigente también es un TF
replaceOne(
  { _id: orderId,
    $or: [ { eventVersion: { $lt: v }, status: "TECHNICAL_FAILURE" },
           { eventVersion: v, eventId: eId, status: "TECHNICAL_FAILURE" } ] },
  { _id: orderId, status: "TECHNICAL_FAILURE", ..., publication: { status: "NOT_REQUIRED" } },
  { upsert: true })

// Paso 2 (tras E11000): anotar el fallo sobre un resultado terminal más viejo, sin reemplazarlo
updateOne(
  { _id: orderId, eventVersion: { $lt: v }, status: { $in: ["APPROVED", "REJECTED"] } },
  { $set: { lastTechnicalFailure: { eventId, eventVersion: v, reason, failedAt } } })
```

Si el paso 2 no encuentra documento, se relee y se clasifica:

| Documento vigente | Acción |
|---|---|
| TF de versión menor (lo insertó otro proceso entre medias) | Reintentar el paso 1 (bucle acotado) |
| Versión mayor | Obsoleto |
| Misma versión, otro `eventId` | Conflicto |
| Mismo `eventId` | Duplicado |

**Lectura previa como optimización.** Antes de llamar a las APIs se lee el documento por `_id`. Si ya revela un
duplicado, obsoleto o conflicto, se evita trabajo HTTP inútil. Esta lectura puede quedar desactualizada bajo
concurrencia y por eso **no es la garantía**; la garantía es la escritura condicional.

**Alternativa descartada: reclamar primero** (insertar `PROCESSING` antes de llamar a las APIs). Requiere
*leases* con expiración para no dejar pedidos bloqueados si el proceso muere, y añade un estado intermedio más.
El coste de nuestra opción (llamadas HTTP repetidas en duplicados concurrentes, que son raros) es menor que esa
complejidad.

### Política de commit de offsets

- `enable.auto.commit=false`; `AckMode.RECORD`: el contenedor confirma el offset cuando el listener retorna
  **sin excepción**, después de persistir y publicar.
- Resultados manejados (aprobado, rechazado, DLT enviado, duplicado, obsoleto, conflicto) → el listener retorna
  normal → commit.
- Fallo **transitorio** de infraestructura → excepción → `DefaultErrorHandler` con backoff exponencial (máx. 30 s
  entre intentos) y **sin límite de intentos**: hace *seek* y reintenta el mismo registro.
  - Se configura así de forma explícita porque, por defecto, al agotar reintentos el handler **salta el registro y
    confirma su offset**, lo que perdería el pedido.
  - Solo entran aquí excepciones transitorias enumeradas:
    - de MongoDB: `MongoTimeoutException`, `MongoSocketException`, `MongoNotPrimaryException`, `MongoWriteConcernException`;
    - de Kafka: cualquier `RetriableException` (incluye la `TimeoutException` de Kafka) y la
      `java.util.concurrent.TimeoutException` que lanza `send().get(15 s)`.
  - Antes de clasificar se **desenvuelve la causa** (`ExecutionException` → `KafkaProducerException` → causa real).
    Sin ese paso, todo fallo de publicación caería en `UNEXPECTED_ERROR`.
  - El backoff por tipo de excepción se implementa con `setBackOffFunction`.
- Cualquier otra excepción → 3 intentos en total → DLT `UNEXPECTED_ERROR` → commit.
  - Incluye errores permanentes de infraestructura: `RecordTooLargeException`, serialización, autorización, o un
    `WriteError` de MongoDB distinto de E11000.
  - Así ni un bug ni un error permanente bloquean la partición para siempre (*poison pill*).
  - El envío a la DLT lo hace el **mismo publicador propio** que el resto de categorías: un
    `ConsumerRecordRecoverer` que delega en `DeadLetterPort`.
  - No se usa el `DeadLetterPublishingRecoverer` por defecto, que añade cabeceras `kafka_dlt-*` con el *stack trace*
    y no las `x-*` del contrato.

---

## 7. Estrategia de consistencia entre MongoDB y Kafka (detalle en [ADR-002](adr/002-persistence-publication-consistency.md))

**Outbox embebido en el documento del pedido.** El resultado del pedido y el evento que debe publicarse se guardan
en **el mismo documento** (`publication.status`, `publication.eventId`, `publication.payload`). En MongoDB la
escritura de un documento es atómica, así que estado y evento pendiente se confirman juntos **sin transacciones
multi-documento ni CDC**. El `eventId` de salida se genera una sola vez y se persiste: una republicación produce un
mensaje **idéntico** que los consumidores pueden deduplicar.

Secuencia:

1. Escritura condicional con `PENDING`.
2. `send().get(15 s)` con productor idempotente y `acks=all`.
3. `PUBLISHED` **condicional**: `updateOne({_id, "publication.eventId": outEventId, "publication.status": "PENDING"}, ...)`.
   Así un proceso lento nunca marca como publicado un documento que otro ya reemplazó por una versión nueva.
4. Commit del offset.

**Precondición:** MongoDB como *replica set* (de un nodo en Compose) con `writeConcern: majority` y lecturas de
clasificación desde el primario. Con `w:1`, un *failover* podría revertir una escritura `PENDING` cuyo evento ya se
publicó, y aparecería un evento sin pedido.

| Si el proceso muere o falla en… | Estado resultante | Recuperación |
|---|---|---|
| Antes de (1) | Nada persistido, offset sin confirmar | Re-entrega; procesamiento completo |
| Entre (1) y (2) | Pedido `PENDING`, sin evento | Re-entrega → mismo `eventId` + `PENDING` → republica el payload guardado (sin llamar APIs ni recalcular) |
| Entre (2) y (3) | Evento publicado, documento `PENDING` | Re-entrega → republica: **duplicado idéntico** (mismo `eventId` de salida) |
| Entre (3) y (4) | Todo consistente, offset sin confirmar | Re-entrega → duplicado → `PUBLISHED` → commit sin efectos |

Estados inconsistentes que pide evitar el enunciado:

- **Pedido persistido sin evento:** transitorio. Se resuelve por re-entrega porque el offset no se confirma hasta
  `PUBLISHED`.
  - Única excepción: un error no transitorio después del paso (1) va a la DLT `UNEXPECTED_ERROR` y confirma el
    offset, dejando el documento `PENDING`.
  - Para que no quede oculto, el gauge `orders_publication_pending` con alerta por antigüedad es parte del
    **alcance obligatorio**. El *relay* que lo republica sigue siendo opcional.
- **Evento publicado sin pedido persistido:** imposible con la precondición anterior; siempre se persiste (con
  mayoría) antes de publicar.
- **Más de un efecto de negocio por pedido:** imposible; un solo documento por `orderId` con escritura condicional.
  Lo que sí puede ocurrir es la **re-publicación idéntica** del mismo evento de salida (*at-least-once* hacia
  consumidores), deduplicable por `eventId`.

**Red de seguridad opcional:** un *relay* que republique documentos `PENDING` con más de N segundos. No es necesario
para la corrección (la re-entrega ya recupera), pero cubre una intervención manual que salte offsets.

---

## 8. Compatibilidad y evolución de contratos

### Ownership

| Contrato | Propietario | Consumidores | Ubicación |
|---|---|---|---|
| `orders.created.v1` | Equipo productor de pedidos (fuera de alcance) | `order-processor` | `contracts/events/orders.created.v1.schema.json` |
| `GET /products/{productId}` | `products-api` | `order-processor` | `contracts/openapi/products-api.yaml` |
| `GET /clients/{clientId}` | `clients-api` | `order-processor` | `contracts/openapi/clients-api.yaml` |
| `orders.processed.v1` | `order-processor` | Sistemas aguas abajo | `contracts/events/orders.processed.v1.schema.json` |
| `orders.processing.dlt` | `order-processor` | Operación / soporte | `contracts/README.md` |
| Error HTTP (RFC 9457) | Estándar transversal (Tech Lead) | Todos | `contracts/openapi/common/problem.yaml` |

`CODEOWNERS` asigna cada archivo de `contracts/` a su equipo propietario y exige su aprobación para cambiarlo.

### Reglas de evolución

- **Compatible (misma versión):** agregar campos opcionales, agregar endpoints, ampliar un enum **solo si** el
  contrato declara que los consumidores deben tolerar valores desconocidos.
- **Incompatible (nueva versión):** eliminar o renombrar campos, cambiar tipos o semántica, volver obligatorio un
  campo opcional, cambiar el significado de un código HTTP. Se versiona en la ruta (`/v2/products/...`) o en el
  tópico (`orders.created.v2`).
- **Consumidores tolerantes:** ignorar campos desconocidos (Jackson `FAIL_ON_UNKNOWN_PROPERTIES=false`).
  Un **enum desconocido** en un campo que decide el resultado (`taxCategory`, `taxRegime`, `status` de cliente o
  producto, `segment`) **no** se tolera en silencio: se trata como error definitivo, porque decidir con un valor
  desconocido es peor que no procesar.
  - Agregar un valor a esos enums no exige una nueva versión, pero sí **coordinación**: primero se despliega el
    consumidor que lo soporta y solo después el proveedor lo emite.
  - En la salida, los consumidores de `orders.processed.v1` deben tolerar valores nuevos de `reason.code` y tratarlos
    como un rechazo genérico.

### Coordinación entre equipos (*expand and contract*)

1. El productor publica la nueva versión **en paralelo** a la anterior (nueva ruta o tópico).
2. Los consumidores migran a su ritmo; cada uno valida contra el nuevo contrato en CI.
3. Con métricas de uso en cero para la versión vieja durante un periodo acordado, se retira.

Ningún cambio incompatible se despliega sin que el consumidor haya aprobado el PR del contrato.

### OpenAPI generada desde el código ([ADR-003](adr/003-openapi-generation-and-drift.md))

Los contratos HTTP se acordaron a mano antes de programar. Desde la Fase 1 cada servicio **genera** su OpenAPI desde
el código (Huma en Go, `@nestjs/swagger` en NestJS):

- En local, `./run.sh openapi` la exporta a `contracts/openapi/` (en la propuesta inicial se exportaba al arrancar con
  `OPENAPI_EXPORT_PATH`; ver ADR-003). El cambio aparece en `git diff` y viaja en el PR.
- Una prueba de cada servicio falla si la especificación commiteada difiere del código, y CI falla si `oasdiff`
  detecta un cambio incompatible frente a la rama destino (`--fail-on ERR`).
- La primera exportación debe ser semánticamente idéntica al contrato acordado.

### Validación en CI

- **Deriva:** la OpenAPI regenerada debe coincidir con la commiteada (`git diff --exit-code contracts/openapi/`).
- **Lint** de OpenAPI y validación de los JSON Schema; los ejemplos de `contracts/examples` deben validar contra su esquema.
- **Detección de cambios incompatibles** contra `main`:
  - OpenAPI: `oasdiff breaking … --fail-on ERR`. Sin `--fail-on`, `oasdiff` devuelve 0 aunque haya roturas. Un caso
    canario con una rotura conocida debe fallar.
  - Esquemas de eventos: los ejemplos de versiones anteriores deben seguir validando.
- **Lado proveedor:**
  - `products-api` valida sus errores contra `common/problem.yaml`. Validar el resto contra una especificación
    generada desde los mismos tipos sería tautológico.
  - `clients-api` valida sus respuestas reales contra la especificación generada, porque sus decoradores pueden no
    coincidir con lo que devuelve.
- **Lado consumidor:** los stubs WireMock de `order-processor` se construyen desde fixtures en
  `contracts/examples/http/`, que CI valida contra la especificación vigente. Si el contrato cambia, las fixtures
  dejan de validar y el cambio se detecta.

### Información que no debe filtrarse

- `products-api` no expone costo, margen, proveedor, stock ni identificadores internos de almacenamiento.
- `clients-api` no expone identificación fiscal (RFC, NIT, RUC), dirección, contactos ni límites de crédito: el
  cálculo no los necesita.
- `order-processor` persiste un *snapshot* mínimo del cliente (`clientId`, `status`, `segment`, `taxRegime`,
  `market`), sin nombre, y no expone su modelo de persistencia en el evento de salida.

---

## 9. Riesgos y posibles regresiones

| Riesgo | Impacto | Mitigación | Cómo se detecta |
|---|---|---|---|
| Doble procesamiento por duplicados o rebalanceos | Dos efectos de negocio | `_id = orderId` + escritura condicional | Test de concurrencia con dos hilos contra MongoDB real |
| Versión obsoleta sobrescribe una nueva | Estado incorrecto | Filtro `$lt` atómico | Test E2E v2 → v1 |
| Dos versiones de un pedido nuevo se insertan a la vez (zombi tras rebalanceo) | La versión nueva se clasifica como obsoleta y se pierde | Relectura tras E11000 y reintento acotado | Test con dos hilos que insertan v1 y v2 a la vez |
| Un proceso lento marca `PUBLISHED` sobre una versión nueva | El evento de la versión nueva no se publica nunca | `PUBLISHED` condicional a `publication.eventId` | Test del adaptador MongoDB |
| Un fallo técnico de v2 borra el resultado publicado de v1 | La fuente de verdad diverge de lo publicado | `lastTechnicalFailure` sin tocar el resultado vigente | Test E2E v1 aprobado → v2 con API caída |
| Error no transitorio tras persistir `PENDING` | Pedido persistido sin evento | Gauge y alerta obligatorios de `PENDING`; *relay* opcional | Alerta en el entorno |
| Pérdida de pedido al agotar reintentos de infraestructura | Pedido desaparece | `DefaultErrorHandler` sin límite para infraestructura | Test E2E con MongoDB detenido |
| Rebalanceo por procesamiento lento | Re-entregas en cascada | Presupuesto por pedido + `max.poll.records=3` | Métrica de rebalanceos y lag |
| Precisión decimal | Diferencias contables | `BigDecimal` de extremo a extremo: Jackson `USE_BIG_DECIMAL_FOR_FLOATS`, `Decimal128` en MongoDB (Spring Data guarda `BigDecimal` como texto por defecto) | Tests de redondeo + test de persistencia que verifica el tipo BSON |
| `quantity` decimal truncada a entero | Pedido calculado con cantidad incorrecta | Leer `quantity` como decimal y exigir parte fraccionaria cero (`24.0` válida, `24.5` inválida), coherente con JSON Schema | Tests con `24.0` y `24.5` |
| Timeouts de infraestructura ausentes | Un MongoDB o Kafka colgado supera `max.poll.interval.ms` y provoca un rebalanceo | Timeouts explícitos de MongoDB y del productor; `max.poll.records=3` | Revisión de configuración + test con MongoDB detenido |
| Pinning de virtual threads (`synchronized` en librerías, Java 21) | Pérdida de throughput | Medir con `-Djdk.tracePinnedThreads`; condición de revisión en ADR-001 | Prueba de carga opcional |
| Avalancha a la DLT durante una caída de una API | Muchos `TECHNICAL_FAILURE`, *replay* manual | Reintentos acotados; propuesta de pausar el consumer ante tasa de error alta | Alerta por tasa de DLT |
| 404 por error de despliegue interpretado como "no existe" | Rechazos masivos incorrectos | Solo 404 con `code` del contrato es negocio | Test de adaptador con 404 sin cuerpo |
| Cambio de tasas fiscales | Regresión en cálculos | Tabla de impuestos aislada + test parametrizado de toda la matriz | Suite unitaria |

---

## 10. Estrategia de pruebas

| Nivel | Herramientas | Qué demuestra |
|---|---|---|
| Unitarias de dominio (`order-processor`) | JUnit 5, tests parametrizados, AssertJ | Matriz mercado × categoría fiscal; exención por régimen; descuento mayorista en el umbral (19, 20, 21 unidades); redondeo `HALF_UP` por línea y suma de importes redondeados; elegibilidad y razones; validaciones y casos límite. **Golden test** con las cifras del ejemplo de salida del enunciado (1836.00 / 25.56 / 1810.44 / 289.67 / 2100.11). El enunciado aclara que ese ejemplo no es el resultado esperado de su entrada; las cifras cuadran con un cliente `WHOLESALE` de régimen `GENERAL` y ambos productos `STANDARD` en MX, y los datos semilla se definen así a propósito (S16). |
| Arquitectura | ArchUnit | El dominio no depende de infraestructura |
| Aplicación | JUnit 5 + *fakes* en memoria de los puertos | Orquestación y clasificación de resultados sin infraestructura |
| Adaptador HTTP | WireMock | Timeouts, 429 con `Retry-After`, 5xx, 404 con y sin contrato, enum desconocido, número de intentos |
| Adaptador MongoDB | Testcontainers MongoDB | Escritura condicional, `Decimal128`, índices; **concurrencia real**: dos hilos con `CountDownLatch` envían el mismo evento; dos eventos con la misma versión; dos inserciones simultáneas de v1 y v2 de un pedido nuevo. `PUBLISHED` condicional |
| Integración extremo a extremo | Testcontainers Kafka + MongoDB, WireMock, Awaitility | Happy path; rechazo; duplicado; conflicto; obsoleto; transitorio agotado → DLT; definitivo → DLT; reanudación de publicación `PENDING`; fallo técnico de v2 sobre v1 aprobado; cabeceras de la DLT conforme al contrato |
| `products-api` | `testing`, `httptest`, tablas de casos | Servicio, validación, errores, cancelación de contexto, handler |
| `clients-api` | Jest, Supertest | Servicio, validación, filtro de errores, endpoint |

**Simulación de fallos en el entorno completo** (entregable obligatorio): ambas APIs incluyen identificadores
semilla especiales que solo se activan con `FAULT_INJECTION_ENABLED=true` (desactivado por defecto):

| Tipo | Identificadores | Respuesta |
|---|---|---|
| Transitorio | `PRD-FAIL-503`, `CLI-FAIL-429`, `PRD-SLOW` | 503; 429 con `Retry-After`; respuesta más lenta que el read timeout |
| Definitivo | `PRD-FAIL-404-RAW`, `PRD-FAIL-ENUM`, `CLI-FAIL-400` | 404 sin `code` del contrato; `taxCategory` desconocida; 400 |

Así los fallos transitorios y definitivos se pueden demostrar con Docker Compose, no solo con WireMock.

---

## 11. Decisiones descartadas y motivos

| Opción | Motivo del descarte |
|---|---|
| Spring WebFlux / Reactor | Complejidad cognitiva y de depuración sin beneficio: el cuello de botella es la espera de red, que los virtual threads resuelven con código imperativo (ADR-001) |
| Pool fijo de platform threads | Limita el paralelismo de llamadas HTTP por memoria de hilos; obliga a dimensionar pools |
| Colección `processed_events` separada para deduplicar | Dos escrituras sin transacción: si el proceso cae entre ambas, el evento queda "procesado" sin pedido y se pierde |
| Reclamar primero (`PROCESSING` + *lease*) | Requiere expiración de *leases* y un estado intermedio más; mayor complejidad que el coste que evita |
| Transacciones multi-documento de MongoDB | Innecesarias: el outbox vive en el mismo documento, cuya escritura ya es atómica |
| Outbox con CDC (Debezium / Change Streams) | Más infraestructura y operación sin ganancia de corrección en este alcance; es el camino de evolución (ADR-002) |
| Transacciones de Kafka (*exactly-once*) | Solo cubren lectura-proceso-escritura Kafka→Kafka; MongoDB queda fuera de la transacción |
| Publicar primero y persistir después | Si falla la persistencia, los consumidores reaccionan a un pedido que no existe en la fuente de verdad |
| Redis para idempotencia | Otra base de datos que sincronizar; MongoDB ya garantiza unicidad y atomicidad |
| Circuit breaker en v1 | Con el circuito abierto, cada pedido fallaría al instante y se iría a la DLT; la respuesta correcta a una caída es pausar el consumo (opcional) |
| Librería compartida entre servicios | Acopla despliegues y obliga a tres implementaciones; se comparten contratos, no código |
| Framework web en Go (Gin, Echo, Fiber) | `net/http` de Go 1.22 cubre el enrutamiento. Huma se añade solo para generar la OpenAPI desde los tipos (ADR-003) |
| OpenAPI escrita y mantenida a mano | Se desincroniza del código; se reemplaza por generación desde el código con detección de deriva en CI (ADR-003) |
| `StructuredTaskScope` | Es *preview* en Java 21 (requiere `--enable-preview`); no es apto para producción |
| Schema Registry | Útil con muchos productores; aquí los JSON Schema versionados en el repo y validados en CI son suficientes (opcional) |

---

## 12. Plan de implementación incremental

Cada paso es un commit (o un PR pequeño) que deja el repositorio compilando y con pruebas en verde.
**Lo opcional va al final** y solo si el alcance obligatorio está completo.

| Fase | Pasos | Verificación al cerrar la fase |
|---|---|---|
| **0. Fundaciones** | Esta propuesta · ADR-001 y ADR-002 · contratos (OpenAPI, JSON Schema, error, DLT) · plan de liderazgo técnico | Los contratos son válidos y los ejemplos validan |
| **1. Servicios satélite** | `products-api`: dominio, repositorio y semilla → operación Huma y errores → exportación de OpenAPI (idéntica al contrato acordado) → health, apagado controlado, Dockerfile. `clients-api`: módulo, servicio y repositorio → controller, validación y filtro → exportación de OpenAPI → health, Dockerfile. Docker Compose con Kafka (KRaft), MongoDB, tópicos y ambas APIs | `go test`, `npm test`, `curl` a ambas APIs dentro de Compose |
| **2. Dominio de `order-processor`** | Scaffold Spring Boot + regla ArchUnit → validación → cálculo → elegibilidad → caso de uso con puertos y *fakes* | JUnit y ArchUnit en verde, sin infraestructura |
| **3. Adaptadores (slice vertical)** | HTTP con timeouts y reintentos → MongoDB con escritura condicional → Kafka (listener, publisher, DLT) → E2E happy path y rechazo → `order-processor` en Compose + script para publicar un evento de ejemplo | Testcontainers en verde; flujo manual de punta a punta en Compose |
| **4. Robustez y cierre** | E2E de duplicado, conflicto y obsoleto → E2E de fallos (transitorio, definitivo, reanudación `PENDING`) → logs estructurados con MDC y transiciones → gauge y alerta de `PENDING` → CI (build, tests, lint, contratos, gitleaks) → README, notas de implementación y uso de IA | Suite completa en verde; CI en verde |
| **5. Opcionales** (en orden) | Relay de `PENDING` → métricas con Micrometer → validación de respuestas contra OpenAPI en los proveedores → `GET /orders/{orderId}` + Flutter → caché de productos con TTL → prueba de carga | Cada una con su propia prueba |

---

## Anexo A — Modelo persistido (colección `orders`)

```jsonc
{
  "_id": "ORD-MX-000147",                  // orderId: unicidad natural del pedido
  "schemaVersion": 1,                      // evolución del documento sin migraciones forzadas
  "eventId": "01J8ZP6M5E4RH0K7Y2N9A3TQWX", // evento que produjo este resultado
  "eventVersion": 1,
  "occurredAt": "2026-09-18T15:42:10Z",
  "status": "APPROVED",                    // APPROVED | REJECTED | TECHNICAL_FAILURE
  "market": "MX", "currency": "MXN", "channel": "C1",
  "client": { "clientId": "CLI-99821", "status": "ACTIVE", "segment": "WHOLESALE",
              "taxRegime": "GENERAL", "market": "MX" },          // snapshot mínimo, sin PII
  "lines": [{
    "productId": "PRD-001", "sku": "BEB-600-PET", "productStatus": "ACTIVE", "taxCategory": "STANDARD",
    "quantity": 24, "unitPrice": 35.5,
    "grossSubtotal": 852.00, "discountRate": 0.03, "discount": 25.56, "netSubtotal": 826.44,
    "taxRate": 0.16, "taxAmount": 132.23, "lineTotal": 958.67      // Decimal128
  }],
  "totals": { "grossSubtotal": 1836.00, "discount": 25.56, "netSubtotal": 1810.44,
              "tax": 289.67, "grandTotal": 2100.11 },
  "reason": null,                          // { code, detail, productIds? } si REJECTED o TECHNICAL_FAILURE
  "lastTechnicalFailure": null,            // { eventId, eventVersion, reason, failedAt }: fallo de una versión nueva
                                           // que no reemplazó el resultado vigente (§6)
  "receivedAt": "2026-09-18T15:42:10.512Z",
  "processedAt": "2026-09-18T15:42:10.947Z",
  "trace": { "correlationId": "…", "topic": "orders.created.v1", "partition": 1, "offset": 4521,
             "externalAttempts": 3 },
  "publication": {
    "status": "PUBLISHED",                 // PENDING | PUBLISHED | NOT_REQUIRED (TECHNICAL_FAILURE)
    "eventId": "7b1e…",                    // id del evento de salida, fijo para republicaciones
    "payload": { },                        // evento orders.processed.v1 listo para (re)publicar
    "publishedAt": "2026-09-18T15:42:11.003Z"
  }
}
```

**Índices**

| Índice | Uso |
|---|---|
| `_id` (implícito, único) | Unicidad por pedido; base de la idempotencia |
| `{ eventId: 1 }` | Diagnóstico: buscar por el evento recibido |
| `{ status: 1, processedAt: -1 }` | Consultas operativas por estado |
| `{ "client.clientId": 1, processedAt: -1 }` | Historial por distribuidor |
| `{ "publication.status": 1, processedAt: 1 }` con `partialFilterExpression: { "publication.status": "PENDING" }` | Gauge y alerta de publicaciones pendientes; *relay* opcional |

Los índices se crean al arrancar mediante un inicializador idempotente (`createIndex` no falla si ya existe).
`schemaVersion` permite leer documentos antiguos y migrar de forma perezosa cuando cambie el esquema.

---

## Anexo B — Observabilidad

**Logs.** JSON estructurado en los tres servicios. En `order-processor` el MDC lleva `orderId`, `eventId`,
`correlationId`, `partition` y `offset` durante todo el procesamiento de un mensaje. Cada transición deja una
línea con `event` explícito:

`RECEIVED → VALIDATED | INVALID → DUPLICATE | STALE | VERSION_CONFLICT → ENRICHED → DECIDED(status) → PERSISTED → PUBLISHED | DLT_SENT`

`VALIDATED` no tiene línea propia: la validación ocurre en el caso de uso y la capa `application` no puede usar un *logger* (regla ArchUnit). `ENRICHED` implica que la validación pasó; un fallo se ve como `INVALID`.

Nunca se registran payloads completos, nombres de clientes ni *stack traces* en la DLT.

**Métricas propuestas** (Micrometer → Prometheus):

| Métrica | Tipo | Etiquetas | Para qué |
|---|---|---|---|
| `orders_processed_total` | counter | `status`, `market` | Éxito y rechazo |
| `orders_rejected_total` | counter | `reason` | Por qué se rechaza |
| `orders_duplicates_total` | counter | `type` = `same_event`, `stale`, `version_conflict` | Duplicados y desorden |
| `external_call_retries_total` | counter | `target`, `cause` | Salud de las APIs |
| `external_call_duration` | timer | `target`, `outcome` | Latencia de dependencias |
| `orders_dlt_total` | counter | `category` | Volumen y tipo de fallos |
| `order_processing_duration` | timer | `status` | Latencia del worker |
| `order_end_to_end_lag` | timer | — | `processedAt − occurredAt` |
| `orders_publication_pending` | gauge | — | Pedidos persistidos sin publicar. **Obligatoria**, con alerta si alguno supera 60 s |
| `infra_retries_total` | counter | `resource` = `mongodb`, `kafka` | Particiones bloqueadas por infraestructura |
| `orders_null_key_total` | counter | — | Productores que publican sin clave |
| `kafka_consumer_lag` | gauge | `partition` | Atascos o bloqueos de partición |

**Cómo investigar un pedido que "se envió" pero no aparece aprobado ni rechazado**

1. **¿Llegó a Kafka?** Buscar en `orders.created.v1` por clave `orderId` (o por `eventId`). Si no está, el problema
   es del productor: escalar con la evidencia.
2. **¿Está atascado?** Revisar el *lag* del grupo en la partición de esa clave. Lag creciente con reintentos de
   infraestructura en los logs indica partición bloqueada por MongoDB o Kafka.
3. **¿Fue a la DLT?** Filtrar `orders.processing.dlt` por `x-order-id` / `x-event-id`. La categoría explica por qué:
   `VALIDATION_ERROR` (no se persiste por diseño), `VERSION_CONFLICT`, `EXTERNAL_*`.
4. **¿Qué dice MongoDB?** Consultar `orders` por `_id`: `TECHNICAL_FAILURE` (ver `reason`), `publication.status =
   PENDING` (persistido sin publicar), o un `eventVersion` mayor que el enviado (el evento era obsoleto).
5. **¿Qué dicen los logs?** Filtrar por `orderId` / `eventId`: la última transición registrada indica dónde se detuvo.
6. **Corregir y prevenir:** *replay* desde la DLT si aplica, y una prueba o alerta que cubra el caso.

---

## Anexo C — Patrones de arquitectura y de diseño

Un patrón se aplica solo si resuelve un problema concreto de este alcance. Para cada uno se indica dónde se usa o
por qué **no** se usa: el descarte justificado es tan importante como la adopción.

### C.1 Patrones de arquitectura

| Patrón | ¿Se aplica? | Dónde y cómo | Justificación |
|---|---|---|---|
| **Orientada a eventos (Event-Driven)** | **Sí** | Entrada (`orders.created.v1`) y salida (`orders.processed.v1`, `orders.processing.dlt`) por Kafka. Estilos: *event notification* y *event-carried state transfer* (el evento de salida lleva estado y totales, así los consumidores no consultan a `order-processor`). | Desacopla en el tiempo al productor de pedidos, al procesador y a los consumidores aguas abajo; absorbe picos; permite *replay*. **No** es *event sourcing*: el estado es el documento del pedido, no un log de eventos. |
| **Microservicios** | **Sí, con matices** | Tres servicios con despliegue independiente, dueños de sus datos y de su contrato (*database per service*). | Ownership por equipo y stack. **Matiz aceptado:** `order-processor` tiene acoplamiento temporal síncrono con las dos APIs (si caen, el pedido termina en `TECHNICAL_FAILURE`). Se elige así para decidir con datos frescos de elegibilidad y se mitiga con reintentos y *replay*. Evolución: caché con TTL o réplica local alimentada por eventos de catálogo. |
| **Hexagonal (puertos y adaptadores)** | **Sí, solo en `order-processor`** | Dominio puro, casos de uso con puertos, adaptadores de Kafka, HTTP y MongoDB (§4). Lo garantiza una regla ArchUnit. | Ahí viven las reglas de negocio y la consistencia, que deben probarse sin infraestructura. |
| **En capas (N-Tier)** | **Sí, en los satélites** | Go: operación HTTP → servicio → repositorio. NestJS: controller → service → repository. | Para un servicio de consulta, tres capas dan separación suficiente. La hexagonal completa sería sobreingeniería. |
| **Monolítica** | No | — | El enunciado exige tres componentes en tres stacks. **Monorepo no es monolito:** un repositorio con tres unidades de despliegue independientes. |
| **CQRS** | No | Escritura y lectura (`GET /orders/{id}` opcional) usan el mismo documento. | No hay consultas que requieran un modelo distinto. Se adoptaría para reportes o búsquedas por cliente: una proyección de lectura alimentada por `orders.processed.v1`. |
| **Serverless (FaaS)** | No | — | El consumidor de Kafka es de larga vida, mantiene orden por partición y gestiona offsets. Los *cold starts* y los límites de ejecución no encajan, y el entorno es local con Docker. |

**Patrones de integración y resiliencia que el diseño sí usa** (no figuran en la lista, pero son los que deciden la
corrección):

| Patrón | Dónde |
|---|---|
| Transactional Outbox (embebido en el documento) | §7, ADR-002 |
| Idempotent Consumer | §6 |
| Concurrencia optimista / escritura condicional por versión | §6 |
| Dead Letter Channel | §5, `contracts/README.md` |
| Retry con backoff exponencial y jitter; Timeout y *deadline* | §5 |
| Bulkhead (semáforo de llamadas por pedido) | §5, ADR-001 |
| Competing Consumers con particionado por clave | ADR-001 |
| Anti-Corruption Layer (mapeos explícitos en los bordes) | §3, §4 |
| Correlation Identifier (`X-Correlation-Id`, MDC) | Anexo B |
| *Contract-first* en la Fase 0; *code-first* con detección de deriva desde la Fase 1 | §8, ADR-003 |
| Health Check y apagado controlado | §3, §10 |

**Descartados de forma explícita:** Saga (no hay transacción distribuida de varios pasos con compensación: un solo
servicio escribe), Circuit Breaker (§11), Event Sourcing, API Gateway y Service Mesh (fuera de alcance local).

### C.2 Patrones de diseño

| Patrón | ¿Se aplica? | Dónde | Justificación |
|---|---|---|---|
| **Repository** | **Sí** | `OrderRepositoryPort` (MongoDB), `Repository` de productos (Go), `ClientsRepository` (NestJS) | El negocio no sabe si los datos vienen de MongoDB o de memoria; en los satélites permite reemplazar la semilla por una base de datos sin tocar handlers. |
| **Data Mapper** | **Sí** (sobre documentos, no tablas) | Mapeos dominio ↔ `OrderDocument` ↔ mensajes y DTOs | El dominio no conoce BSON, JSON ni DTOs externos (§4); cada lado evoluciona por separado. |
| **Unit of Work** | **No** | — | Cada operación escribe **un solo documento**, y su atomicidad la da MongoDB. Haría falta si el outbox pasara a una colección separada (evolución en ADR-002). |
| **Adapter** | **Sí** | Todos los adaptadores de la hexagonal (`RestClient` → `ProductCatalogPort`, Kafka → `ProcessOrderUseCase`, etc.) | Es el núcleo del estilo hexagonal. |
| **Facade** | **Sí, implícito** | `ProcessOrderUseCase` es la única puerta de entrada a la aplicación; el listener de Kafka solo la invoca | Oculta la orquestación (validar, enriquecer, decidir, persistir, publicar) tras una operación. |
| **Decorator** | **Sí** | En `infrastructure/http`, `RetryingProductCatalog` envuelve **solo al adaptador HTTP** (`HttpProductCatalog`), no al puerto de aplicación. Clasifica con excepciones propias de esa capa (que transportan `retryAfter`), así el puerto no expone conceptos HTTP y se respeta §5 ("reintentos solo en el adaptador HTTP"). Composición de dentro hacia fuera: llamada HTTP → reintentos → métricas. El *fan-out* paralelo, el semáforo y el *deadline* de 10 s viven en la capa de aplicación (`ProcessOrderService`, solo con `java.util.concurrent`), que llama al puerto una vez por producto (§4, §5, ADR-001). *Middleware* de Go (correlación, *recover*, logging) envuelve `http.Handler`. Interceptores de NestJS. | Añade comportamiento transversal sin tocar el adaptador ni el dominio, y cada pieza se prueba aislada. |
| **Proxy** | Solo si se implementa la caché opcional | Proxy de caché con TTL sobre `ProductCatalogPort` | Hoy no hay caché; ver §12 (opcionales). |
| **Singleton** | No como patrón manual | Los *beans* de Spring y los *providers* de NestJS tienen ámbito singleton gestionado por el contenedor de inyección | Se evita el singleton GoF con estado global mutable: acopla y dificulta las pruebas. |
| **Factory Method** | No | Se usan **factorías estáticas** en *value objects* (`Money.of`, `Market.from`) que validan invariantes | No hay jerarquías cuyo tipo concreto deba decidir una subclase; se nombra honestamente lo que se usa. |
| **Builder** | Solo en pruebas | *Test data builders* de pedidos y eventos | En producción, *records* inmutables con constructor canónico bastan. |
| **Strategy** | **Parcial** | Elegibilidad: lista ordenada de `EligibilityRule` (cliente existe, activo, mismo mercado, productos…). Cada regla es intercambiable y el orden fija la precedencia (S17). | **Impuestos no usan Strategy:** son una tabla de datos (mercado × categoría). Una clase por mercado sería una abstracción sin variación de comportamiento. |
| **Observer** | A nivel de arquitectura | Publicación y suscripción mediante Kafka | No hay un bus de eventos interno: no existe una necesidad en el código que lo justifique. |
| **Command** | Ligero | `ProcessOrderCommand`: objeto inmutable de entrada al caso de uso | Sin *undo* ni colas internas; la cola real es Kafka. |
