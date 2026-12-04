# B2B Orders Platform

Plataforma de procesamiento de pedidos B2B para distribuidores de Latinoamérica (MX, CO, PE). Consume pedidos de
Kafka, valida el contrato, consulta dos APIs internas, calcula precios e impuestos por mercado, aplica las reglas de
elegibilidad, persiste el resultado en MongoDB y publica el resultado en Kafka. Duplicados, reentregas y fallos
parciales se resuelven de forma explícita, y un resultado nunca se publica sin estar persistido.

```mermaid
flowchart LR
    P[Productor de pedidos] -->|orders.created.v1| K[(Kafka)]
    K --> OP[order-processor<br/>Java 21 · Spring Boot 3.5]
    OP -->|"GET /clients/{id}"| CA[clients-api<br/>NestJS 11]
    OP -->|"GET /products/{id}?market="| PA[products-api<br/>Go · Huma v2]
    OP <-->|pedidos y resultados| M[(MongoDB<br/>replica set rs0)]
    OP -->|orders.processed.v1| K
    OP -->|orders.processing.dlt| K
    K -->|orders.processed.v1| D[Consumidores aguas abajo]
    K -->|orders.processing.dlt| O[Operador]
    O -->|"GET /orders/{orderId}"| OP
```

**Documentación:** [propuesta de arquitectura](docs/architecture-proposal.md) · [ADRs](docs/adr) ·
[requisitos y amenazas](docs/requirements-and-threat-model.md) · [notas de implementación](docs/implementation-notes.md) ·
[liderazgo técnico](docs/technical-leadership.md) · [contratos](contracts/README.md) · [prueba de carga](docs/load-test.md) ·
[changelog](CHANGELOG.md)

## Componentes

| Ruta | Contenido |
|---|---|
| `order-processor/` | Worker y núcleo de negocio. Java 21, Spring Boot 3.5. Hexagonal: `domain/`, `application/` (casos de uso y puertos), `infrastructure/` (Kafka, MongoDB, HTTP, observabilidad) |
| `products-api/` | Catálogo de productos. Go, `net/http` + Huma v2; la OpenAPI sale de los tipos ([ADR-003](docs/adr/003-openapi-generation-and-drift.md)) |
| `clients-api/` | Clientes y distribuidores. NestJS 11, TypeScript estricto |
| `e2e/` | Suite QA de regresión: Playwright Test, solo API, contra un entorno en marcha. No es un despliegue |
| `contracts/` | Interfaces: OpenAPI de las tres APIs, JSON Schema de los dos eventos y ejemplos válidos e inválidos |
| `infra/kafka/` | Imagen `kafka-init`: crea los tópicos y termina |
| `infra/observability/` | Reglas de alerta (`alerts.yml`) y sus pruebas `promtool` |
| `scripts/` | `smoke-test.sh`, `deploy.sh`, `publish-sample-order.sh`, `check-openapi-breaking.sh`, `check-container-policy.sh` |
| `run.sh` | Punto de entrada único ([ADR-005](docs/adr/005-simplified-local-delivery.md)) |
| `docker-compose.yml` | Definición de la plataforma; la usan staging y production |
| `docker-compose.override.yml` | Solo desarrollo: publica Kafka y MongoDB en `127.0.0.1` |
| `docs/` | Arquitectura, ADRs, requisitos, notas de implementación, liderazgo técnico y prueba de carga |

## Requisitos

Solo **Docker** (Docker Desktop, o Docker Engine ≥ 28 en Linux) y **git**. En Windows, ejecuta `./run.sh` desde Git
Bash. No hace falta instalar Go, Node ni Java: todo se compila y se prueba en contenedores. No hay credenciales,
cuentas ni archivos `.env` que configurar. Con los tres entornos a la vez, asigna 8 GB de memoria a Docker Desktop.

## Ejecutar

```sh
./run.sh up          # construye y levanta desarrollo, espera a healthy y ejecuta el smoke test (exit 0 = sano)
./run.sh test        # pruebas de los tres servicios, en contenedores
./run.sh down -v     # detiene desarrollo y borra sus volúmenes
```

| Comando | Qué hace |
|---|---|
| `./run.sh up` | Desarrollo (`b2b-orders-dev`): construye, levanta y ejecuta el smoke test |
| `./run.sh test` | Go (vet, race, cobertura ≥ 90 %), NestJS (typecheck, lint, unitarias, endpoint) y Java (`mvnw verify -DskipITs`) |
| `./run.sh openapi` | Regenera `contracts/openapi` desde el código; revisa con `git diff contracts/openapi` |
| `./run.sh staging` | Construye el código commiteado (HEAD) y despliega staging, con smoke test |
| `./run.sh production` | Igual, en production |
| `./run.sh e2e [dev\|staging]` | Suite QA contra un entorno en marcha (dev por defecto). Nunca production |
| `./run.sh load [dev\|staging]` | Prueba de carga (1000 pedidos a 50/s). Nunca production |
| `./run.sh tools up\|down [dev\|staging]` | Kafka UI (solo lectura) y Prometheus locales (opcional). Nunca production |
| `./run.sh smoke [env]` | Smoke test de un entorno en marcha (dev por defecto) |
| `./run.sh status` | Entornos en marcha |
| `./run.sh down [env] [-v]` | Detiene un entorno (dev por defecto); `-v` borra sus volúmenes |
| `./run.sh help` | Lista los comandos |

Logs: `docker compose logs -f order-processor`. Redesplegar un servicio tras un cambio:
`docker compose up -d --build --wait products-api`.

## Despliegue local

Un mismo host ejecuta tres entornos. Cada uno es un proyecto de Compose independiente, con sus volúmenes y puertos.

| Entorno | Comando | Proyecto | `order-processor` · `products-api` · `clients-api` | Kafka y MongoDB en el host |
|---|---|---|---|---|
| **dev** | `./run.sh up` | `b2b-orders-dev` | 28080 · 28081 · 28082 | 9094 y 27017, solo en `127.0.0.1` |
| **staging** | `./run.sh staging` | `b2b-orders-staging` | 18080 · 18081 · 18082 | No publicados |
| **production** | `./run.sh production` | `b2b-orders-production` | 8080 · 8081 · 8082 | No publicados |

- **dev** es para desarrollar. Carga `docker-compose.override.yml` (puertos de Kafka y MongoDB). Los fallos simulados se
  activan con `FAULT_INJECTION_ENABLED=true ./run.sh up`.
- **staging** es el entorno de pruebas. Se despliega desde el código commiteado y ahí se ejecuta la suite QA
  (`./run.sh e2e staging`).
- **production** es el entregable. Usa las mismas imágenes que staging, con la simulación de fallos forzada a `false`
  (aunque exista un `.env`) y sin suite QA. Se niega a desplegar si hay cambios sin commit.

Ambos despliegues construyen desde `git archive HEAD`, así que `node_modules`, `target` o `.env` no entran en las
imágenes. Las imágenes se etiquetan con el árbol de git y con la versión `1.0.0`. Tras esperar a `healthy`, ejecutan el
smoke test. Si algo falla, se corrige con un commit nuevo y se vuelve a desplegar: no hay *rollback*
([limitaciones](#limitaciones-pendientes-y-mejoras-futuras)).

## Publicar un pedido de ejemplo y verificarlo

Con desarrollo levantado (`./run.sh up`), publica el evento de `contracts/examples/orders.created.v1.valid.json`
(pedido `ORD-MX-000147`, clave = `orderId`):

```sh
sh scripts/publish-sample-order.sh        # también acepta `staging` y un archivo de evento propio
```

1. **Kafka: resultado.** En Git Bash, antepón `MSYS_NO_PATHCONV=1` a los comandos con rutas `/opt/...` del contenedor.

   ```sh
   docker compose -p b2b-orders-dev exec kafka /opt/kafka/bin/kafka-console-consumer.sh \
     --bootstrap-server kafka:9092 --topic orders.processed.v1 --from-beginning --max-messages 1
   ```

   El resultado es `APPROVED` con total 2100.11. Si el evento termina en `orders.processing.dlt`, las cabeceras `x-*`
   explican la causa (`--property print.headers=true`).

2. **MongoDB: estado persistido.** `publication.status` pasa de `PENDING` a `PUBLISHED`:

   ```sh
   docker compose -p b2b-orders-dev exec mongodb mongosh --quiet orders --eval \
     'db.orders.find({_id: "ORD-MX-000147"}, {status: 1, eventVersion: 1, totals: 1, "publication.status": 1}).toArray()'
   ```

3. **API: lectura del resultado** (endpoint interno, sin autenticación; ver [limitaciones](#limitaciones-pendientes-y-mejoras-futuras)):

   ```sh
   curl -i http://127.0.0.1:28080/orders/ORD-MX-000147
   ```

4. **Logs: una línea JSON por transición** (`RECEIVED`, `ENRICHED`, `DECIDED`, `PERSISTED`, `PUBLISHED`):

   ```sh
   docker compose -p b2b-orders-dev logs order-processor | grep ORD-MX-000147
   ```

Publicar el mismo archivo otra vez produce `DUPLICATE` y ningún segundo resultado. El script rechaza `production`. No
forma parte del despliegue ni del smoke test.

### Investigar un pedido que no aparece

1. `GET /orders/{orderId}`: si existe con `publication.status: PENDING`, el resultado está persistido pero no publicado.
2. Busca el `orderId` en `orders.processing.dlt` (cabecera `x-order-id`): la categoría indica el tipo de fallo.
3. Logs: la última transición del `orderId` indica dónde se detuvo. Un `EXTERNAL_RETRY` repetido, un `PENDING` que no
   avanza o `orders_publication_pending` > 0 requieren atención.
4. Si el pedido nunca llegó a `orders.created.v1`, revisa el productor y el lag del grupo `order-processor`. El
   significado de cada transición está en el [Anexo B](docs/architecture-proposal.md#anexo-b--observabilidad).

### Consultar los datos en Kafka y MongoDB

La consulta directa de Kafka y MongoDB es para **staging** (y desarrollo, con `b2b-orders-dev`). En production no se
accede a los datos así: el pedido se consulta con `GET /orders/{orderId}`, las métricas y los logs. Staging no publica
los puertos de Kafka ni de MongoDB, así que se usa `docker compose exec` sobre su proyecto. En Git Bash, exporta antes
`MSYS_NO_PATHCONV=1`. Todos los comandos son de solo lectura.

```sh
export MSYS_NO_PATHCONV=1
P="docker compose -p b2b-orders-staging"
```

**Kafka**

```sh
# Tópicos, particiones y configuración
$P exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --describe --topic 'orders\..*'

# Último offset de cada partición (cuántos mensajes hay)
$P exec kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server kafka:9092 --topic orders.processed.v1

# Lag del consumidor: LAG > 0 son pedidos aún sin procesar
$P exec kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:9092 --describe --group order-processor

# Leer un tópico desde el principio, con clave (orderId) y cabeceras; termina tras 5 s sin mensajes
$P exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 \
  --topic orders.processed.v1 --from-beginning --timeout-ms 5000 \
  --property print.key=true --property print.headers=true

# Lo mismo para la DLT; las cabeceras x-error-category y x-error-reason explican el fallo
$P exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 \
  --topic orders.processing.dlt --from-beginning --timeout-ms 5000 --property print.headers=true
```

Para un pedido concreto, añade `| grep ORD-MX-000147` al consumidor. El consumidor de consola usa un grupo propio y
temporal: no mueve los offsets de `order-processor`. Al agotar `--timeout-ms` imprime `TimeoutException` y el total de
mensajes leídos: es el final normal, no un error.

**MongoDB** (base `orders`, colección `orders`; el modelo está en el
[Anexo A](docs/architecture-proposal.md#anexo-a--modelo-persistido-colección-orders))

```sh
# Pedidos por estado de negocio y de publicación
$P exec mongodb mongosh --quiet orders --eval \
  'db.orders.aggregate([{$group: {_id: {status: "$status", publication: "$publication.status"}, n: {$sum: 1}}}]).toArray()'

# Un pedido completo (líneas, totales, motivo, trazabilidad y publicación)
$P exec mongodb mongosh --quiet orders --eval 'db.orders.findOne({_id: "ORD-MX-000147"})'

# Últimos 5 pedidos procesados, resumidos
$P exec mongodb mongosh --quiet orders --eval \
  'db.orders.find({}, {status: 1, eventVersion: 1, "totals.grandTotal": 1, "reason.code": 1, "publication.status": 1}).sort({processedAt: -1}).limit(5).toArray()'

# Resultados persistidos pero no publicados (lo que mide orders_publication_pending)
$P exec mongodb mongosh --quiet orders --eval 'db.orders.find({"publication.status": "PENDING"}, {processedAt: 1}).toArray()'

# Fallos técnicos y fallos de versiones nuevas que no reemplazaron el resultado vigente
$P exec mongodb mongosh --quiet orders --eval \
  'db.orders.find({$or: [{status: "TECHNICAL_FAILURE"}, {lastTechnicalFailure: {$ne: null}}]}, {status: 1, reason: 1, lastTechnicalFailure: 1}).toArray()'
```

Los importes son `Decimal128`: `mongosh` los muestra como `Decimal128('2100.11')`. Desde el host, solo en desarrollo,
también puedes conectar un cliente gráfico a `mongodb://127.0.0.1:27017/?directConnection=true`.

## Configuración

Los valores por defecto están en `docker-compose.yml` y en `order-processor/src/main/resources/application.yml`. Para
cambiarlos en el host, copia `.env.example` a `.env` (ignorado por git y por el contexto de build). Ningún valor es
secreto.

### Variables de la plataforma

| Variable | Por defecto | Descripción |
|---|---|---|
| `APP_VERSION` | `dev` | Etiqueta de las imágenes de desarrollo |
| `KAFKA_VERSION` | `4.3.2` | Imagen `apache/kafka` (KRaft) |
| `MONGO_VERSION` | `8.0.38` | Imagen `mongo` |
| `TOPIC_PARTITIONS` | `3` | Particiones de cada tópico. Cambiarlo en un tópico existente falla a propósito |
| `KAFKA_HOST_PORT` · `MONGO_HOST_PORT` | `9094` · `27017` | Puertos de Kafka y MongoDB en el host (solo desarrollo) |
| `PRODUCTS_API_HOST_PORT` · `CLIENTS_API_HOST_PORT` · `ORDER_PROCESSOR_HOST_PORT` | `28081` · `28082` · `28080` | Puertos de las APIs en el host (desarrollo; `deploy.sh` fija staging y production) |
| `FAULT_INJECTION_ENABLED` | `false` | Activa los identificadores que simulan fallos en `products-api` y `clients-api`. Solo `true` o `false`; otro valor impide arrancar. Production lo fuerza a `false` |
| `*_IMAGE` | `b2b-orders/<servicio>:${APP_VERSION}` | Imagen a desplegar. `deploy.sh` exige que esté definida |

### Variables de cada servicio

Se fijan en `docker-compose.yml`. Un valor inválido impide arrancar el servicio.

| Servicio | Variable | Por defecto | Descripción |
|---|---|---|---|
| todos | `PORT` | `8081` · `8082` · `8080` | Puerto HTTP dentro del contenedor |
| todos | `SHUTDOWN_TIMEOUT` | `10s` | Tiempo máximo de drenaje al apagar (en `clients-api`, segundos enteros) |
| `products-api`, `clients-api` | `RATE_LIMIT_PER_SECOND` | `200` | Peticiones por segundo por instancia, ráfaga incluida. Al excederlo, `429 RATE_LIMITED`. Configurable en Compose (`.env` o entorno del host) |
| `order-processor` | `KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092` | Brokers |
| `order-processor` | `KAFKA_GROUP_ID` | `order-processor` | Grupo de consumidores de `orders.created.v1` |
| `order-processor` | `KAFKA_CONCURRENCY` | `3` | Hilos del listener (1–32); igual al número de particiones |
| `order-processor` | `MONGODB_URI` | `mongodb://mongodb:27017/?replicaSet=rs0` | MongoDB. Puede llevar credenciales: nunca se registra en logs ni en errores |
| `order-processor` | `MONGODB_DATABASE` | `orders` | Base de datos (la colección es `orders`) |
| `order-processor` | `CLIENTS_API_URL` · `PRODUCTS_API_URL` | `http://clients-api:8082` · `http://products-api:8081` | URL base de las APIs internas (http o https) |
| `order-processor` | `HTTP_CONNECT_TIMEOUT` · `HTTP_READ_TIMEOUT` | `500ms` · `1500ms` | Timeouts de cada llamada |
| `order-processor` | `HTTP_MAX_ATTEMPTS` | `3` | Intentos por llamada (1–5) |
| `order-processor` | `HTTP_RETRY_AFTER_CAP` | `2s` | Espera máxima aceptada de `Retry-After` |
| `order-processor` | `ORDER_HTTP_BUDGET` | `10s` | Presupuesto total de llamadas HTTP por pedido |
| `order-processor` | `MAX_CONCURRENT_PRODUCT_CALLS` | `8` | Llamadas simultáneas a `products-api` por pedido (1–64) |
| `order-processor` | `PRODUCT_CACHE_TTL` · `PRODUCT_CACHE_MAX_SIZE` | `60s` · `10000` | Caché de productos. `0s` la desactiva. Configurable en Compose (`.env` o entorno del host) |

Otras propiedades de `order-processor` (`order-processor.kafka.*`, `order-processor.mongodb.*`, `order-processor.http.*`)
tienen valores por defecto en `application.yml`. Se cambian con la variable de entorno equivalente o con una propiedad
de Spring.

## Pruebas

| Qué | Cómo | Resultado | Requiere |
|---|---|---|---|
| Unitarias y de endpoint, los tres servicios | `./run.sh test` | Consola | Docker |
| Integración (ITs con Testcontainers: Kafka, MongoDB) | `cd order-processor && ./mvnw -B verify` (Windows: `mvnw.cmd`) | Consola | Docker en el host |
| Cobertura de `order-processor` | `./mvnw verify` (unitarias + ITs) | `order-processor/target/site/jacoco/index.html` | Docker en el host |
| Cobertura de `clients-api` | `cd clients-api && npm run test:cov` | `clients-api/coverage/lcov-report/index.html` | Node 22 |
| Cobertura de `products-api` | `cd products-api && go test -coverprofile=coverage.out ./internal/... && go tool cover -func=coverage.out` | Consola | Go ≥ 1.26.10 |
| Contratos: deriva y compatibilidad | `./run.sh openapi` y `git diff contracts/openapi`; `sh scripts/check-openapi-breaking.sh` | Consola | Docker |
| Regresión funcional (API y flujo por Kafka) | `./run.sh e2e` o `./run.sh e2e staging` | `e2e/playwright-report/html/index.html` | Entorno en marcha |
| Carga | `./run.sh load` | Consola | Entorno en marcha |

**Umbral de cobertura: 90 %** de líneas y ramas por servicio. JaCoCo lo impone en `./mvnw verify` (unitarias más ITs),
Jest en `clients-api` y CI en `products-api`. `./run.sh test` no ejecuta los ITs ni JaCoCo porque el contenedor no tiene
Docker: lo cubren CI y `./mvnw verify` en el host.

**Suite QA** (`e2e/`, Playwright Test, solo API):
- `products-api` y `clients-api`: cuerpos según contrato, errores de negocio (`PRODUCT_NOT_FOUND`,
  `PRODUCT_NOT_AVAILABLE_IN_MARKET`, `CLIENT_NOT_FOUND`), `INVALID_PARAMETER`, `REQUEST_REJECTED` en rutas inexistentes,
  cabeceras de seguridad y simulación de fallos.
- Flujo por Kafka (`e2e/src/orders/order-flow.spec.ts`): aprobación con las cifras de la guía (2100.11), rechazos,
  duplicados sin segunda salida, evento inválido en la DLT y `GET /orders/{orderId}` igual al resultado publicado.
- Cuerpos y eventos validados con `ajv` contra `contracts/`.
- Informe HTML y trazas de los fallos: `e2e/playwright-report/html/index.html` y `e2e/playwright-report/results/`.
  Ábrelo con el navegador.

**Prueba de carga** ([docs/load-test.md](docs/load-test.md)): referencia de staging del 2026-12-03, 1000 pedidos a
50/s: 1000 procesados, 0 en DLT, 17.2 pedidos/s de capacidad sostenida, p95 de 38.3 s.

**Smoke test** (`scripts/smoke-test.sh`, tras cada despliegue): `/health` de los tres servicios; que la red `apps`
**no** alcanza Kafka ni MongoDB; los tres tópicos; el primario de MongoDB. Es no funcional: el comportamiento lo cubre
la suite QA.

**CI** (`.github/workflows/ci.yml`, en runners de GitHub): formato, vet, lint, typecheck, pruebas con cobertura,
contratos (deriva, `oasdiff` con canarios, validación de ejemplos), `gitleaks`, `osv-scanner`, `govulncheck`,
`npm audit`, `hadolint`, `promtool`, `actionlint`, `zizmor`, política de contenedores, despliegue a staging, suite QA
contra staging.

## Infraestructura

```
data  (internal: sin salida)   kafka · mongodb · order-processor · qa-e2e (solo perfil qa)
apps                           products-api · clients-api · order-processor · qa-e2e (solo perfil qa)
```

- Ningún servicio de `apps` alcanza Kafka ni MongoDB. Solo `order-processor` está en ambas redes.
- `qa-e2e` es la excepción RS-10: publica en Kafka y lee resultados. Solo existe bajo el perfil `qa` y nunca se despliega
  en production.
- Solo desarrollo publica puertos de Kafka y MongoDB, en `127.0.0.1`, mediante `docker-compose.override.yml`.

### Kafka

- **Kafka 4.3 en KRaft**, un broker que también es controlador. Sin ZooKeeper. La autocreación de tópicos está desactivada.
- **Healthcheck** TCP al puerto 9092. Es barato a propósito: la disponibilidad del protocolo la comprueba `kafka-init`.
- **`kafka-init`** espera a que el broker responda, crea los tópicos con `--if-not-exists` y reaplica su configuración para
  que un tópico creado con una versión anterior converja. Si las particiones existentes no coinciden con
  `TOPIC_PARTITIONS`, falla con un mensaje claro. Kafka no reduce particiones, y añadirlas cambia el reparto por clave y
  con ello el orden por pedido ([ADR-001](docs/adr/001-concurrency-model.md)).
- **Tópicos** (3 particiones, factor de replicación 1):

| Tópico | Retención | Tamaño máximo | Motivo |
|---|---|---|---|
| `orders.created.v1` | 7 días | 256 KiB | Entrada. El consumidor comprueba el tamaño antes de parsear |
| `orders.processed.v1` | 7 días | 256 KiB | Salida |
| `orders.processing.dlt` | 14 días | 512 KiB | Caben el original y sus cabeceras; tiempo para diagnosticar |

Los tres usan `message.timestamp.type=LogAppendTime`: el broker fija la hora, así que un productor no puede adelantar ni
retrasar la retención ni las métricas de lag.

### MongoDB

- **Replica set `rs0` de un nodo.** `writeConcern: majority` exige un replica set ([ADR-002](docs/adr/002-persistence-publication-consistency.md)).
  Un inicializador idempotente en el healthcheck crea el replica set la primera vez.
- El cliente usa `w: majority` y `readConcern: majority`. Desde el host se conecta con `directConnection=true`.
- Colección `orders`. Índices: `_id` y un índice parcial sobre `publication.status` y `processedAt`, que solo incluye los
  documentos `PENDING` y alimenta el gauge de pendientes. Se crean al arrancar `order-processor`.

Verificación manual:

```sh
docker compose -p b2b-orders-dev exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --describe --topic 'orders\..*'
docker compose -p b2b-orders-dev exec mongodb mongosh --quiet --eval 'rs.status().members.map(m => m.name + " " + m.stateStr)'
```

### Endurecimiento y recursos

- Usuario no root. Sistema de archivos de solo lectura en `products-api`, `clients-api`, `order-processor` y `qa-e2e`;
  `/tmp` en memoria, `noexec` y con tamaño limitado. `cap_drop: ALL` y `no-new-privileges` en todos.
- Excepciones justificadas. MongoDB conserva `CHOWN`, `SETUID`, `SETGID` y `DAC_OVERRIDE` para su *entrypoint* y su
  healthcheck, pero su proceso no tiene capacidades efectivas. Kafka y MongoDB no usan `read_only`. `kafka-init`, de un
  solo uso, tampoco. `scripts/check-container-policy.sh` verifica la política en CI.
- Límites (CPU · memoria) y gracia de apagado:

| Servicio | CPU | Memoria | Gracia |
|---|---|---|---|
| `kafka` · `mongodb` | 1.0 | 1 g | 30 s |
| `order-processor` | 1.0 | 512 m | 20 s |
| `products-api` · `clients-api` | 0.5 | 128 m · 256 m | 15 s |
| `kafka-init` | 0.5 | 256 m | — (un solo uso) |
| `qa-e2e` | 1.0 | 512 m | — (un solo uso) |

Todos los servicios tienen límite de procesos (256; 128 en `kafka-init`). Logs `json-file` con rotación de 10 MB × 3. El
apagado drena en `SHUTDOWN_TIMEOUT` (10 s), menos que la gracia.

## Calidad: cómo se consigue y cómo se valida

### Idempotencia y concurrencia

- **Un documento por pedido**, con `_id = orderId`. Cada escritura lleva la regla en el filtro (versión, `eventId`,
  estado `PENDING`) y no hay "buscar y después guardar": la carrera la resuelve MongoDB. Validado con concurrencia real
  contra MongoDB: dos hilos y 20 repeticiones de inserción simultánea v1/v2.
- **Orden por pedido.** La clave del mensaje es el `orderId` y Kafka ordena dentro de cada partición. Con 3 particiones
  y 3 hilos, los eventos de un pedido se procesan en orden.
- **Efecto único.** Un `eventId` repetido no produce un segundo efecto. Si el resultado sigue `PENDING`, se republica
  el mismo `eventId` de salida. La marca `PUBLISHED` también es condicional.
- **Versiones.** Una `eventVersion` menor que la almacenada se descarta (`STALE`). Mismo `orderId` y versión con otro
  `eventId` va a la DLT como `VERSION_CONFLICT`. Un fallo técnico de una versión nueva no reemplaza un resultado ya publicado.
- **Hilos virtuales** (`spring.threads.virtual.enabled`, [ADR-001](docs/adr/001-concurrency-model.md)): cada llamada HTTP
  corre en un hilo virtual del `JdkClientHttpRequestFactory`.
- **Semáforo de 8 llamadas por pedido** a `products-api` (`MAX_CONCURRENT_PRODUCT_CALLS`), dentro del adaptador HTTP
  detrás de `OrderEnrichmentPort`. Validado con un pedido de 100 ítems: nunca más de 8 peticiones en vuelo.
- **Presupuesto de 10 s por pedido** (`ORDER_HTTP_BUDGET`). Al agotarse se cancelan las llamadas pendientes y el pedido
  queda en `TECHNICAL_FAILURE`.

### Consistencia entre MongoDB y Kafka

- **Persistir antes de publicar.** El resultado se escribe como `PENDING` con `w: majority`, después se publica y se
  marca `PUBLISHED`. El offset se confirma solo tras la publicación (`enable.auto.commit=false`, `AckMode.RECORD`).
- **Outbox embebido.** El documento de `orders` es la fila de la outbox. No hay tabla ni relay, porque escribir un
  documento es atómico en MongoDB ([ADR-002](docs/adr/002-persistence-publication-consistency.md)).
- **Reanudación.** Si el proceso muere entre persistir y publicar, la reentrega del mismo evento encuentra `PENDING` y
  republica el resultado guardado sin volver a llamar a las APIs. Probado por E2E de reanudación; el corte real del proceso
  está pendiente.
- **Gauge `orders_publication_pending`.** Cuenta resultados persistidos hace más de 60 s que siguen `PENDING`. Se lee de
  MongoDB en cada *scrape* ([Observabilidad](#observabilidad)).

### Resiliencia

| Mecanismo | Valor | Motivo |
|---|---|---|
| Timeouts | conexión 500 ms, lectura 1,5 s | Una dependencia lenta no retiene el worker |
| Reintentos HTTP | 3 intentos, backoff exponencial de base 200 ms y factor 3, con *jitter* | Fallos transitorios: 429, 5xx, timeout, conexión rechazada |
| `Retry-After` | Espera acotada a 2 s; cuenta como intento | Evita esperas largas con un servicio saturado |
| Presupuesto por pedido | 10 s | Límite duro de todo el pedido |
| Error definitivo | Sin reintento → `TECHNICAL_FAILURE` + DLT `EXTERNAL_DEFINITIVE_ERROR` | 400, 401, 403, 404 sin `code`, cuerpo ilegible, enum desconocido |
| Transitorio agotado | → `TECHNICAL_FAILURE` + DLT `EXTERNAL_TRANSIENT_EXHAUSTED` | Nunca hay aprobación parcial |
| Persistencia o publicación | Reintento sin límite, backoff máximo 30 s; la partición se bloquea | Nada se pierde ni se salta |
| Error inesperado | 3 intentos → DLT `UNEXPECTED_ERROR` → commit | La partición sigue |

- **DLT** `orders.processing.dlt`: el mensaje original sin modificar y las cabeceras `x-*` del
  [contrato](contracts/README.md#ordersprocessingdlt). Categorías: `VALIDATION_ERROR`, `VERSION_CONFLICT`,
  `EXTERNAL_TRANSIENT_EXHAUSTED`, `EXTERNAL_DEFINITIVE_ERROR`, `UNEXPECTED_ERROR`. La escribe un publicador propio, no el
  *recoverer* por defecto de Spring Kafka, que añadiría trazas de error.
- **Sin circuit breaker.** Cada pedido ya está acotado (3 intentos, 10 s). Si la infraestructura no responde, el
  consumidor se detiene en la partición y reintenta sin perder mensajes. Un breaker añadiría estado compartido sin
  acortar la latencia de un pedido.
- **Sin cola de trabajos (Bull/BullMQ).** Kafka ya es la cola: orden por partición, reintento por offset y backlog
  persistente.

### Errores

- **Negocio frente a técnico.** Un pedido inelegible es `REJECTED`: resultado válido, publicado y terminal para esa
  versión. Un fallo técnico es `TECHNICAL_FAILURE`: sin resultado de negocio y reintentable. Nunca se mezclan.
- **Respuestas de error** en los tres servicios: RFC 9457 (`application/problem+json`) con `code` estable,
  `correlationId` y `timestamp`. Los clientes deciden por `code` y `status`, nunca por `title` ni `detail`.
- **Mensajes genéricos.** Un 5xx no muestra causa ni *stack trace*, y los valores rechazados no se repiten en `detail`.
  La causa queda en el log.

### Seguridad

Mapeo resumido de OWASP API Security Top 10 (2023). Detalle en [requisitos y amenazas](docs/requirements-and-threat-model.md).

| Riesgo | Cómo se aborda |
|---|---|
| API1 BOLA, API5 BFLA | No aplica: las APIs son internas y no hay usuarios finales ni autorización por objeto |
| API2 Autenticación rota | **Pendiente.** Sin autenticación entre servicios en local ([limitaciones](#limitaciones-pendientes-y-mejoras-futuras)) |
| API3 Propiedades expuestas | DTOs cerrados. Eventos y documento guardan solo campos de dominio; sin datos fiscales ni de contacto |
| API4 Consumo de recursos | Límite de peticiones por instancia, límites de cabeceras y de formulario en Tomcat, timeouts, presupuesto por pedido y semáforo de 8 |
| API6 Flujos de negocio | Riesgo aceptado: el precio viene del evento y ninguna API lo valida (T-02) |
| API7 SSRF | Identificadores con patrón `^[A-Za-z0-9_-]{1,64}$`; URLs con plantilla |
| API8 Configuración | Cabeceras de seguridad en los tres servicios (`nosniff`, `no-store`, `default-src 'none'`), sin `X-Powered-By`, actuator limitado, errores sin detalle interno |
| API9 Inventario | Contratos versionados en `contracts/`; CI detecta cambios incompatibles y deriva respecto al código |
| API10 Consumo de APIs | Respuestas validadas: enum desconocido y claves duplicadas son errores definitivos; `Content-Type` estricto; cuerpo ≤ 64 KiB; sin redirecciones |

Otros controles: validación estricta antes de operar (tamaño de mensaje, escala de `unitPrice` ≤ 2 decimales, topes de
`quantity`, `unitPrice` y `eventVersion`); deserialización a DTOs fijos, sin tipos desde el cable; sin secretos en el
repositorio ni en las imágenes (`gitleaks`); contenedores endurecidos; versiones exactas, escaneo de CVE y una excepción
temporal documentada ([ADR-006](docs/adr/006-spring-webmvc-cve-exception.md)).

**Sin datos personales en logs:** no aparecen nombres de cliente, identificaciones fiscales, cargas completas ni
secretos. Las cabeceras de correlación entrantes se validan o se regeneran.

**Limitación de peticiones:** `products-api` y `clients-api` aplican un límite global por instancia
(`RATE_LIMIT_PER_SECOND`, 200 por defecto) y responden `429 RATE_LIMITED` con `Retry-After: 1`. Es un límite de
instancia, no por cliente. `order-processor` trata el 429 como transitorio.

### Observabilidad

- **Logs JSON** con el mismo esquema en los tres servicios: `timestamp` (ISO-8601, UTC), `level`, `service`, `message` y
  contexto. `order-processor` añade `logger` y `thread`. Una prueba por servicio falla si la salida se aparta del esquema.
- **Campos de trazabilidad** en `order-processor`: `orderId`, `eventId`, `correlationId`, `partition`, `offset` y `event`
  (la transición). El `correlationId` es el `eventId` del pedido y viaja como `X-Correlation-Id` hacia las APIs.
- **Transiciones** del [Anexo B](docs/architecture-proposal.md#anexo-b--observabilidad), una línea por transición:
  `RECEIVED`, `ENRICHED`, `DECIDED`, `PERSISTED`, `PUBLISHED`, `DLT_SENT`, `DUPLICATE`, `STALE`, `VERSION_CONFLICT`, `INVALID`.
- **`GET /health`** es *liveness* en los tres servicios: "el proceso responde". No comprueba dependencias, para que una
  caída breve de Kafka o MongoDB no reinicie el servicio en bucle.
- **`GET /prometheus`** en `order-processor` es la única exposición además de `/health`. Métricas:

| Métrica | Tipo | Etiquetas | Significado |
|---|---|---|---|
| `orders_publication_pending` | gauge | — | Resultados persistidos hace más de 60 s y aún `PENDING`. `NaN` si MongoDB no responde |
| `orders_processed_total` | counter | `status`: `approved`, `rejected`, `technical_failure` | Pedidos procesados |
| `orders_dlt_total` | counter | `category` | Mensajes enviados a la DLT |
| `orders_duplicates_total` | counter | `type`: `duplicate`, `stale`, `version_conflict` | Eventos descartados sin efecto |
| `order_processing_duration` | timer | `status` | Duración del procesamiento de un pedido |
| `orders_product_cache_requests_total` | counter | `result`: `hit`, `miss` | Uso de la caché de productos |

- **Alertas** ([`infra/observability/alerts.yml`](infra/observability/alerts.yml)): `OrdersPublicationPending` (gauge > 0
  durante 30 s) y `OrdersPublicationPendingUnknown` (gauge `NaN` o ausente durante 5 min). CI valida las reglas con
  `promtool check rules` y `promtool test rules` ([`alerts.test.yml`](infra/observability/alerts.test.yml)).

### Herramientas locales de observabilidad (opcional)

Para la defensa y la depuración hay dos herramientas **locales**, definidas en
[`docker-compose.tools.yml`](docker-compose.tools.yml). Son QA de dev y staging: **nunca se despliegan a production**
(`scripts/deploy.sh` solo carga `docker-compose.yml`, y `./run.sh tools` rechaza production). No tienen autenticación;
la excepción de red es [RS-26](docs/requirements-and-threat-model.md) y el riesgo [T-37](docs/requirements-and-threat-model.md).

| Herramienta | Qué es | dev | staging |
|---|---|---|---|
| Kafka UI (kafbat) | Interfaz web de Kafka (tópicos, mensajes, grupos), conectada a `kafka:9092` en **modo solo lectura** y sin configuración dinámica | http://127.0.0.1:28085 | http://127.0.0.1:18085 |
| Prometheus | Recoge `GET /prometheus` de `order-processor` cada 15 s (retención 1 día) y carga `infra/observability/alerts.yml` | http://127.0.0.1:28090 | http://127.0.0.1:18090 |

```sh
./run.sh tools up staging     # el entorno debe estar en marcha; sin argumento, dev
./run.sh tools down staging
```

Cada entorno usa su propio proyecto (`b2b-orders-<env>-tools`) y se une a sus redes. Los puertos solo escuchan en
`127.0.0.1` y se cambian con `TOOLS_CONSOLE_PORT` y `TOOLS_PROMETHEUS_PORT`. Consumen unos 280 MiB en total (Kafka UI ~245 MiB,
límite 384 MiB; Prometheus ~37 MiB, límite 256 MiB); la UI tarda ~1 min en quedar `ONLINE`. No hay Grafana, para ahorrar memoria.

- **Alertas:** Prometheus en `/alerts` (reglas en `/rules`). Sin pedidos atascados aparecen en verde.
- **PromQL de ejemplo:** `rate(orders_processed_total[5m])`, `sum by (status) (increase(orders_processed_total[1h]))`,
  `orders_publication_pending` y `rate(order_processing_duration_seconds_sum[5m]) / rate(order_processing_duration_seconds_count[5m])`
  (duración media). El *timer* no publica *buckets*, así que no hay percentiles.
- **Métricas tras el primer pedido:** `orders_processed_total` y `order_processing_duration_*` no existen hasta que se
  procesa el primer pedido; antes, esas consultas no devuelven datos.
- **Trazas:** no hay trazas distribuidas ([Limitaciones](#limitaciones-pendientes-y-mejoras-futuras)); se sigue un pedido
  por su `correlationId` en los logs.

### Caché

- Caché en memoria (Caffeine) de las consultas a `products-api`, detrás del puerto `ProductCache`, intercambiable.
- **TTL 60 s** (`PRODUCT_CACHE_TTL`) y **máximo 10 000 entradas**. Un producto cambiado puede verse desactualizado como
  máximo un TTL. `0s` la desactiva. También guarda las respuestas negativas definitivas (no encontrado, no vendido) durante un TTL; nunca los errores transitorios. Los clientes no se cachean.

### Versionado

- **Plataforma:** SemVer. Versión `1.0.0`, etiqueta `v1.0.0`. Historial en [CHANGELOG.md](CHANGELOG.md), formato Keep a Changelog.
- **Servicios:** `1.0.0` en su manifiesto (`pom.xml`, `package.json`) y en la etiqueta de su imagen.
- **Contratos:** versionados aparte, con `info.version` en cada OpenAPI y `.v1` en los nombres de tópico. Los cambios
  compatibles (campo opcional, endpoint nuevo) no cambian de versión. Los incompatibles abren una versión nueva en
  paralelo. Reglas en [contracts/README.md](contracts/README.md#evolución-y-versionado).

## Funcionalidades opcionales (PDF §18)

Se abordaron después de cerrar el alcance obligatorio.

| Opcional | Estado | Evidencia o motivo |
|---|---|---|
| Caché de productos con expiración explícita | ✅ | Caffeine, TTL 60 s y 10 000 entradas ([Caché](#caché)) |
| Métricas reales con Actuator/Micrometer | ✅ | `/prometheus`, gauge de pendientes y alertas probadas con `promtool` ([Observabilidad](#observabilidad)) |
| Contract tests | ✅ | Deriva de la OpenAPI y `oasdiff` en CI; respuestas de las APIs y evento `orders.processed.v1` validados contra `contracts/` ([Pruebas](#pruebas)) |
| Prueba de carga pequeña y análisis | ✅ | 1000 pedidos a 50/s en staging ([docs/load-test.md](docs/load-test.md)) |
| Estrategia de outbox | ✅ sin *relay* | El documento del pedido es la outbox ([ADR-002](docs/adr/002-persistence-publication-consistency.md)). La reentrega del mismo evento republica un `PENDING`; un *relay* que republique `PENDING` antiguos queda como mejora, y mientras tanto el gauge y la alerta lo hacen visible |
| Cancelación y *backpressure* | 🟡 parcial | Presupuesto de 10 s por pedido que cancela las llamadas pendientes; semáforo de 8 llamadas; la partición se detiene si MongoDB o Kafka no responden; `429` con `Retry-After` en las APIs. No hay pausa explícita del consumidor ([Resiliencia](#resiliencia)) |
| Schema registry | ⚪ descartado | Con un productor y dos eventos bastan los JSON Schema versionados en `contracts/` y validados en CI. Merece la pena con muchos productores o evolución frecuente de esquemas |
| Extensión Flutter | ⚪ no implementada | Ver abajo. El endpoint que la habilita, `GET /orders/{orderId}`, sí está implementado |

### Extensión Flutter: por qué no y cómo se haría

**Por qué no.** El tiempo se dedicó a las reglas de negocio, la idempotencia y las pruebas de fallos, que son lo que la
guía evalúa primero. La guía también advierte que una extensión superficial no suma más que una explicación sólida de
sus límites. Se dejó lista la parte de servidor: `GET /orders/{orderId}` devuelve el resultado persistido, con contrato
en `contracts/openapi/order-processor.yaml` y errores RFC 9457 (`INVALID_ORDER_ID` 400, `ORDER_NOT_FOUND` 404,
`SERVICE_UNAVAILABLE` 503).

**Diseño previsto**, cubriendo lo que la guía evalúa:

- **Capas.** `data` (cliente HTTP y DTOs que reflejan el contrato), `application` (caso de uso "consultar pedido" y
  mapeo a un modelo de presentación) y `ui` (pantalla de búsqueda y detalle). La UI no conoce los DTOs.
- **Estado.** Un estado sellado `Idle | Loading | Empty | Success(order) | Failure(error)`, gestionado con un
  `ChangeNotifier` o un `Cubit`. `Empty` corresponde al `404 ORDER_NOT_FOUND`: el pedido no existe, no es un error.
- **Búsquedas consecutivas.** Cada búsqueda lleva un identificador de petición; solo se aplica la respuesta de la última.
  Una respuesta tardía de una búsqueda anterior se descarta. Antes de llamar se valida el `orderId` con el mismo patrón
  del contrato.
- **Errores y reintento.** `400` se muestra como entrada inválida sin reintento; `503`, timeout y error de red ofrecen
  "Reintentar"; `500` muestra un mensaje genérico con el `correlationId` para soporte.
- **Contrato.** Importes como texto decimal, nunca `double`; `REJECTED` muestra `reason.code` y los productos afectados;
  `TECHNICAL_FAILURE` se presenta como "en revisión", no como rechazo.
- **Pruebas.** Unitarias del caso de uso y del gestor de estado (incluida la respuesta tardía descartada) y de widget
  para cada estado, con el cliente HTTP simulado.
- **UI.** Material 3 básico: campo de búsqueda, indicador de carga, tarjeta de estado, tabla de líneas y totales.

## Limitaciones, pendientes y mejoras futuras

**Pendiente de la entrega**

- **E2E sin cubrir:** MongoDB caído durante el procesamiento; proceso muerto entre persistir y publicar (la reanudación
  `PENDING` sí está probada, el corte real no); *replay* de la DLT; reemplazo v1 → v2 con dos eventos de salida (la
  persistencia sí está probada); reentrega de un fallo técnico que pasa a `APPROVED`.
- **Herramienta de *replay* de la DLT:** no existe. Reenviar a mano el mensaje original a `orders.created.v1` es posible,
  pero no está probado ni auditado.

**Limitaciones conocidas**

- **Sin autenticación ni TLS entre componentes.** Kafka y MongoDB no tienen credenciales; el límite de confianza es la red
  `data` de Compose. `GET /orders/{orderId}` es un endpoint interno sin autenticación. En producción: SASL_SSL o mTLS con
  ACL por tópico y grupo, usuarios de mínimo privilegio en MongoDB e identidad de servicio entre APIs.
- **`/prometheus` y `/health` comparten el puerto HTTP** del servicio, sin autenticación. No exponen datos de pedidos ni de
  clientes. En producción irían en un puerto de gestión separado o en una red de monitorización.
- **Sin *readiness*.** Solo hay *liveness*. Una dependencia caída no aparece en `/health`; el consumidor se detiene por su cuenta.
- **`kafkajs` sin mantenimiento desde 2023** (solo en la suite QA, no en los servicios): se acepta mientras sea herramienta de pruebas; sustituir por otro cliente si aparece una vulnerabilidad.
- **Sin *rollback*.** Un despliegue defectuoso se corrige con un commit nuevo y un nuevo despliegue. El script de entrega
  no tiene vuelta atrás.
- **Un broker de Kafka y un nodo de MongoDB** (factor de replicación 1). Simulan el despliegue; no demuestran tolerancia
  a la caída de un nodo.
- **Precio sin validar:** el precio unitario viene del productor y `products-api` no expone precios. Riesgo aceptado (T-02).
- **Capacidad:** 17 pedidos/s sostenidos con la configuración por defecto, frente a 50/s de entrada en la prueba de
  carga ([análisis](docs/load-test.md#análisis)).
- **Imágenes:** `clients-api` incluye `swagger-ui-dist` como dependencia transitiva de `@nestjs/swagger`, aunque no
  sirve la interfaz de Swagger.
- **Spring Boot 3.5** deja de tener soporte de código abierto el 2026-06-30. El enunciado exige Spring Boot 3.x. La
  migración a Spring Boot 4 queda pendiente ([ADR-006](docs/adr/006-spring-webmvc-cve-exception.md)).
- **Protección de ramas:** el repositorio no tiene reglas de rama mientras sea privado en el plan gratuito.

**Mejoras futuras, por orden de valor**

1. Autenticación entre servicios y TLS en Kafka y MongoDB.
2. Puerto de gestión separado para `/prometheus` y *readiness*; Grafana y trazas distribuidas (hoy solo Prometheus local y `correlationId`).
3. Herramienta de *replay* de la DLT, auditada, que revalide el mensaje y registre quién lo reenvía.
4. E2E de los casos pendientes (MongoDB caído, proceso muerto, *replay*).
5. Más particiones, más instancias de `order-processor` y una nueva prueba de carga.
6. Migración a Spring Boot 4.
7. Métricas del Anexo B que aún no existen, y la aplicación Flutter del enunciado (opcional, no implementada).

## Uso de herramientas de IA

Esta sección recoge hechos del desarrollo (PDF §16).

- **Herramienta:** Claude Code, con subagentes especializados. Cada fase pasó una revisión de código y una de
  seguridad en paralelo.
- **Para qué se usó:** desarrollar la solución a partir del análisis y el diseño del autor: implementación, pruebas,
  documentación y revisiones.
- **Decisiones del autor:** el diseño de la solución por fases, y cada fase se prueba y avanza solo tras su revisión.
  Además: staging es el único entorno de pruebas; el despliegue va separado de la suite QA; `taxRegime SIMPLIFIED` se
  trata como `GENERAL` (PDF §7); ante una ambigüedad decide primero la guía del enunciado.
- **Integración:** el autor aprobó e integró cada PR tras un CI en verde. Las verificaciones en staging se hicieron con
  su autorización explícita.
- **Verificado personalmente:** las reglas de elegibilidad y de precios frente a la guía, incluidas las cifras del
  ejemplo (total 2100.11); el despliegue en staging y la suite de regresión; el diff de cada PR antes de integrarlo.
- **Sugerencia descartada:** CI/CD con un *runner* propio en la máquina local y un registro de imágenes
  ([ADR-004](docs/adr/004-ci-cd-local-deployment.md)). Se reemplazó por `run.sh` y CI solo en runners de GitHub
  ([ADR-005](docs/adr/005-simplified-local-delivery.md)): el *runner* propio añadía complejidad y superficie de ataque
  en el host sin aportar nada que la prueba necesitara. Con el mismo criterio se descartaron las reglas de negocio que la
  guía no detalla, los patrones sin un problema concreto (circuit breaker, Bull) y la sobreingeniería en general.
