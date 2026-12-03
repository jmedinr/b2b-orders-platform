# B2B Orders Platform

Plataforma de procesamiento de pedidos B2B para distribuidores de Latinoamérica (MX, CO, PE).

```
Kafka (orders.created.v1) → order-processor (Java 21 / Spring Boot 3)
                               ├─→ products-api (Go)
                               ├─→ clients-api (NestJS)
                               ├─→ MongoDB
                               └─→ Kafka (orders.processed.v1 | orders.processing.dlt)
```

> **Estado:** alcance obligatorio completo (fases 0 a 4 del
> [plan](docs/architecture-proposal.md#12-plan-de-implementación-incremental)). Lo no terminado, las desviaciones y los
> riesgos residuales están en las [notas de implementación](docs/implementation-notes.md).

**Documentación:** [propuesta de arquitectura](docs/architecture-proposal.md) (escrita antes de implementar) ·
[notas de implementación](docs/implementation-notes.md) · [liderazgo técnico](docs/technical-leadership.md) ·
[requisitos y amenazas](docs/requirements-and-threat-model.md) · [ADRs](docs/adr) · [contratos](contracts).

## Guía rápida para evaluadores

Solo necesitas **Docker** (Docker Desktop, o Docker Engine ≥ 28 en Linux) y **git**. No hace falta instalar Go,
Node ni Java, ni configurar credenciales, cuentas ni archivos `.env`: todo se compila y se prueba dentro de
contenedores.

```sh
git clone https://github.com/jmedinr/b2b-orders-platform.git
cd b2b-orders-platform
./run.sh up        # construye y levanta todo, y ejecuta el smoke test (exit 0 = sano)
./run.sh test      # pruebas de los tres servicios, en contenedores
./run.sh down -v   # al terminar: detiene y borra los datos
```

- En Windows, ejecuta `./run.sh` desde **Git Bash**. Sin bash, lo equivalente a `up` es
  `docker compose up -d --build --wait`.
- Los servicios quedan en `127.0.0.1`: order-processor `:28080`, products-api `:28081`, clients-api `:28082`
  (`GET /health`). Todo vive en el proyecto de Compose `b2b-orders-dev` y no toca nada más de tu Docker.
- La primera ejecución descarga imágenes y dependencias, y tarda unos minutos.
- Para ver el flujo completo de entrega (staging → production) en tu máquina: [Entornos y despliegue](#entornos-y-despliegue).

## Estructura

| Ruta | Contenido |
|---|---|
| `docs/architecture-proposal.md` | Propuesta de arquitectura (escrita antes de implementar) |
| `docs/adr/` | Architecture Decision Records |
| `docs/technical-leadership.md` | Plan de conducción para un equipo de 4 personas |
| `docs/implementation-notes.md` | Diferencias con la propuesta, deuda técnica y riesgos residuales |
| `docs/requirements-and-threat-model.md` | Requisitos (RF/RNF/RS), casos de uso y de abuso, matriz de amenazas STRIDE y trazabilidad a pruebas |
| `contracts/` | Contratos: OpenAPI de las APIs internas y JSON Schemas de los eventos |
| `infra/kafka/` | Imagen de provisión de tópicos (`kafka-init`) |
| `run.sh` | Punto de entrada único: levantar, probar, desplegar a staging/production y detener ([ADR-005](docs/adr/005-simplified-local-delivery.md)) |
| `scripts/smoke-test.sh` | Verificación no funcional de un despliegue: salud, aislamiento de red, tópicos y MongoDB |
| `scripts/deploy.sh` | Despliegue de imágenes ya construidas a staging o production, con *rollback* automático y, en production, la comprobación de que la simulación de fallos está apagada (lo invoca `run.sh`) |
| `e2e/` | Suite QA *end-to-end* (TypeScript, Jest), separada del despliegue: se ejecuta con `./run.sh e2e` ([QA end-to-end](#qa-end-to-end)) |
| `scripts/check-container-policy.sh` | Política de endurecimiento de contenedores (RS-09), ejecutada en CI |
| `docker-compose.yml` | Definición del despliegue (la que usan staging y production) |
| `docker-compose.override.yml` | Solo para desarrollo: publica Kafka y MongoDB en el host |
| `.github/` | Workflow de CI, Dependabot, CODEOWNERS, configuración de `zizmor` |
| `order-processor/` | Worker y núcleo de negocio (Java 21, Spring Boot 3.5) |
| `products-api/` | Catálogo de productos (Go, `net/http` + Huma v2, que genera la OpenAPI desde los tipos, [ADR-003](docs/adr/003-openapi-generation-and-drift.md)) |
| `clients-api/` | Clientes / distribuidores (NestJS 11, TypeScript estricto) |

## Requisitos

| Herramienta | Versión | Para qué |
|---|---|---|
| Docker Desktop, o Docker Engine ≥ 28 en Linux | Compose ≥ 2.20 | **Lo único obligatorio**: ejecutar y probar toda la plataforma |
| git + bash (en Windows, Git Bash) | — | Clonar y usar `run.sh` |
| Go | ≥ 1.26.10 (lo exige Huma v2.41) | Opcional: desarrollar `products-api` fuera de contenedores |
| Node.js | 22 LTS | Opcional: desarrollar `clients-api` fuera de contenedores |
| JDK | 21 (compila con `release 21`; JDK superiores sirven para desarrollar) | Opcional: desarrollar `order-processor` fuera de contenedores |

En Linux se exige Docker Engine ≥ 28: en versiones anteriores, otros equipos de la misma red podían alcanzar
puertos publicados solo en `127.0.0.1`.

## Ejecución

```sh
./run.sh up                 # construye, levanta y ejecuta el smoke test
./run.sh status             # entornos en marcha
./run.sh smoke              # vuelve a verificar (dev por defecto; también staging o production)
./run.sh e2e                # suite QA end-to-end contra dev (también staging; nunca production)
docker compose logs -f <servicio>
./run.sh down               # detiene (conserva datos)
./run.sh down -v            # detiene y borra los volúmenes de Kafka y MongoDB
```

`./run.sh help` lista todos los comandos. Los entornos staging y production se explican en
[Entornos y despliegue](#entornos-y-despliegue).

Redesplegar un servicio tras un cambio, como en un despliegue real:

```sh
docker compose up -d --build --wait products-api
```

### Grafo de despliegue

Las dependencias se cumplen por *healthchecks* (`depends_on` con condición):

```
kafka ──healthy──→ kafka-init (crea tópicos y termina) ──completed──┐
mongodb ──healthy───────────────────────────────────────────────────┤
products-api ──healthy──────────────────────────────────────────────┼──→ order-processor
clients-api ──healthy───────────────────────────────────────────────┘
```

`products-api` y `clients-api` no dependen de nada y arrancan en paralelo con la infraestructura.

### Servicios

| Servicio | URL desde el host | Imagen | Estado |
|---|---|---|---|
| `products-api` | `:28081` dev · `:18081` staging · `:8081` production (`GET /health`) | `b2b-orders/products-api` (distroless, ~15 MB) | `GET /products/{productId}?market=`, OpenAPI en `GET /openapi.json` (ver [Probar las APIs](#probar-las-apis)) |
| `clients-api` | `:28082` dev · `:18082` staging · `:8082` production (`GET /health`) | `b2b-orders/clients-api` (node 22 alpine sin npm/yarn) | `GET /clients/{clientId}` (ver [Probar las APIs](#probar-las-apis)) |
| `order-processor` | `:28080` dev · `:18080` staging · `:8080` production (`GET /health`) | `b2b-orders/order-processor` (temurin 21 JRE, ~340 MB) | Dominio y caso de uso (Fase 2); adaptadores HTTP, MongoDB y Kafka cableados (Fase 3); consume `orders.created.v1`, publica `orders.processed.v1` y `orders.processing.dlt`; `GET /health` es *liveness* |

`GET /health` significa *liveness* en los tres: "el proceso funciona", sin comprobar dependencias. La
*readiness* (dependencias disponibles) se expondrá aparte cuando un servicio las use.

**Endurecimiento de los tres servicios de aplicación:**
- usuario no root, sistema de archivos de solo lectura (`order-processor` tiene `/tmp` en memoria, sin
  ejecución y con tamaño máximo), sin *capabilities* y con `no-new-privileges`;
- límites de CPU, memoria y procesos, y rotación de logs;
- apagado controlado: cada servicio drena conexiones con un timeout (`SHUTDOWN_TIMEOUT`) menor que su
  `stop_grace_period`, así hoy un apagado normal no llega a SIGKILL. En `order-processor` el timeout aplica a
  cada fase del ciclo de vida de Spring: cuando se añadan los *listeners* de Kafka habrá más fases, y el
  `stop_grace_period` se dimensionará como fases × timeout.

**Infraestructura:**
- Kafka corre sin *capabilities*. MongoDB conserva solo las 4 que necesitan su *entrypoint* (para bajar de root
  a su propio usuario) y su *healthcheck*. `mongod` corre sin *capabilities* efectivas.
- Tienen límites de CPU, memoria y procesos, y 30 s de gracia para cerrar logs y *checkpoints*.
- `kafka-init` corre sin *capabilities* y con `no-new-privileges`.

**Redes:** `data` (Kafka, MongoDB) y `apps` (las dos APIs) están separadas. Solo `order-processor` está en ambas:
las APIs no pueden alcanzar Kafka ni MongoDB.

### Infraestructura local

| Componente | Desde otros contenedores | Desde el host |
|---|---|---|
| Kafka | `kafka:9092` (red `data`) | `127.0.0.1:9094`, **solo en desarrollo manual** |
| MongoDB (*replica set* `rs0`, un nodo) | `mongodb://mongodb:27017/?replicaSet=rs0` | `mongodb://127.0.0.1:27017/?directConnection=true`, **solo en desarrollo manual** |

- **Puertos de infraestructura solo en desarrollo.** Kafka y MongoDB no tienen autenticación, así que sus puertos en
  el host viven en `docker-compose.override.yml`. Compose carga ese archivo cuando se ejecuta sin `-f`. Los
  despliegues de CI/CD usan solo `docker-compose.yml`, así que en staging y production Kafka y MongoDB no son
  accesibles desde el host (RS-10).
- **Healthcheck de Kafka:** comprueba que el puerto TCP acepta conexiones, en 1 ms. La disponibilidad real del
  protocolo la verifica `kafka-init`, que reintenta hasta que el broker responde antes de crear los tópicos. La
  sonda anterior arrancaba una JVM en cada comprobación y, con dos entornos en la misma máquina, superaba su
  timeout y dejaba al broker *unhealthy* (ver notas de implementación).

- **MongoDB** corre como *replica set* de un nodo porque el diseño escribe con `writeConcern: majority`
  ([ADR-002](docs/adr/002-persistence-publication-consistency.md)). Desde el host se usa `directConnection=true`:
  el miembro se anuncia como `mongodb:27017`, un nombre que solo resuelve dentro de la red de Compose.
- **Kafka** anuncia su listener externo como `127.0.0.1` (no `localhost`), para que ningún cliente del host intente
  primero `::1`.
- **Tópicos:** se crean de forma explícita (la autocreación del broker está desactivada) con 3 particiones:

| Tópico | Retención |
|---|---|
| `orders.created.v1` | 7 días |
| `orders.processed.v1` | 7 días |
| `orders.processing.dlt` | 14 días (tiempo para diagnosticar y hacer *replay*) |

Si `TOPIC_PARTITIONS` no coincide con las particiones de un tópico ya existente, `kafka-init` falla con un mensaje
explicativo, en vez de ignorarlo. Cambiar particiones altera el reparto de claves y, con él, el orden por pedido.

Verificación manual:

```sh
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --describe --topic 'orders\..*'
docker compose exec mongodb mongosh --quiet --eval 'rs.status().members.map(m => m.name + " " + m.stateStr)'
```

> En Git Bash para Windows, antepón `MSYS_NO_PATHCONV=1` a los comandos con rutas absolutas del contenedor
> (`/opt/...`); si no, Git Bash las convierte en rutas de Windows.

### Logs

Los tres servicios escriben una línea JSON por evento con el mismo esquema:

```json
{"timestamp": "2026-12-02T06:31:05.142Z", "level": "INFO", "service": "products-api", "message": "server started", "...": "contexto"}
```

- `level` usa `DEBUG`, `INFO`, `WARN`, `ERROR` (y `TRACE`, `FATAL` donde aplique).
- `timestamp` es ISO-8601 en UTC. La precisión de la fracción varía: milisegundos en Go y NestJS, nanosegundos en
  Java. Los consumidores de logs deben parsearlo como fecha, no ordenarlo como texto.
- `order-processor` añade `logger` y `thread` como contexto.
- `correlationId` se añadirá con el primer endpoint de negocio.

Cada servicio tiene una prueba que falla si su salida se aparta del esquema.

## Configuración

Los valores por defecto están en `docker-compose.yml`. Para cambiarlos, copia `.env.example` a `.env` (ignorado por
git y por los contextos de build de Docker). Ningún valor es sensible.

| Variable | Por defecto | Descripción |
|---|---|---|
| `KAFKA_VERSION` | `4.3.2` | Imagen `apache/kafka` (KRaft, sin ZooKeeper); también la de `kafka-init` |
| `MONGO_VERSION` | `8.0.38` | Imagen `mongo` |
| `KAFKA_HOST_PORT` | `9094` | Puerto de Kafka en el host |
| `MONGO_HOST_PORT` | `27017` | Puerto de MongoDB en el host |
| `TOPIC_PARTITIONS` | `3` | Particiones de cada tópico |
| `APP_VERSION` | `dev` | Etiqueta de las imágenes construidas |
| `PRODUCTS_API_HOST_PORT` | `28081` | Puerto de `products-api` en el host (desarrollo; staging y production los fija `deploy.sh`) |
| `CLIENTS_API_HOST_PORT` | `28082` | Puerto de `clients-api` en el host (desarrollo) |
| `ORDER_PROCESSOR_HOST_PORT` | `28080` | Puerto de `order-processor` en el host (desarrollo) |
| `PRODUCTS_API_IMAGE`, `CLIENTS_API_IMAGE`, `ORDER_PROCESSOR_IMAGE`, `KAFKA_INIT_IMAGE` | imagen local `b2b-orders/<servicio>:${APP_VERSION}` | Imagen a desplegar. `scripts/deploy.sh` exige `b2b-orders/<servicio>:[staging-verified-]<versión>` o una imagen fijada por *digest* (`…@sha256:…`); nunca `latest` |

Variables de cada servicio (se fijan en `docker-compose.yml`; un valor inválido impide arrancar):

| Servicio | Variable | Por defecto | Descripción |
|---|---|---|---|
| todos | `PORT` | `8081` / `8082` / `8080` | Puerto HTTP dentro del contenedor (1–65535) |
| todos | `SHUTDOWN_TIMEOUT` | `10s` | Tiempo máximo de drenaje al apagar. En `clients-api`, segundos enteros (`10s`); al vencer, el proceso termina igualmente |
| `products-api`, `clients-api` | `FAULT_INJECTION_ENABLED` | `false` | Activa los identificadores que simulan fallos (solo `true` o `false`). Se pasa desde el host: `FAULT_INJECTION_ENABLED=true ./run.sh up`. En production siempre es `false` (`deploy.sh` lo fuerza y comprueba la configuración de los contenedores en marcha; si no, hace *rollback*). En dev y staging, `./run.sh e2e` verifica que el comportamiento coincide con lo configurado. Con un valor distinto de `true`/`false` el servicio no arranca |
| `order-processor` | `KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092` | Brokers de Kafka |
| `order-processor` | `KAFKA_GROUP_ID` | `order-processor` | *Consumer group* de `orders.created.v1` |
| `order-processor` | `KAFKA_CONCURRENCY` | `3` | Hilos del listener (1–32); igual al número de particiones |
| `order-processor` | `MONGODB_URI` | `mongodb://mongodb:27017/?replicaSet=rs0` | MongoDB (*replica set*: `w: majority`). Puede llevar credenciales: no se escribe en logs ni en errores |
| `order-processor` | `MONGODB_DATABASE` | `orders` | Base de datos; la colección es `orders` |
| `order-processor` | `CLIENTS_API_URL`, `PRODUCTS_API_URL` | `http://clients-api:8082`, `http://products-api:8081` | URL base de las APIs internas (http o https) |
| `order-processor` | `HTTP_CONNECT_TIMEOUT`, `HTTP_READ_TIMEOUT` | `500ms`, `1500ms` | Timeouts de las llamadas a las APIs |
| `order-processor` | `HTTP_MAX_ATTEMPTS`, `HTTP_RETRY_AFTER_CAP` | `3`, `2s` | Intentos por llamada (1–5) y tope de la espera por `Retry-After` |
| `order-processor` | `ORDER_HTTP_BUDGET` | `10s` | Presupuesto duro de todas las llamadas HTTP de un pedido |
| `order-processor` | `MAX_CONCURRENT_PRODUCT_CALLS` | `8` | Llamadas simultáneas a `products-api` por pedido (1–64) |

Los demás límites de `order-processor` (`order-processor.kafka.*`: `max-poll-records` 3, `max-poll-interval` 5 min, timeouts del productor, *backoff* de infraestructura de 30 s; `order-processor.mongodb.*`: timeouts de 2/3/5 s) son propiedades de Spring con esos valores por defecto, validadas al arrancar; se cambian con las propiedades de Spring (por ejemplo `--order-processor.kafka.max-poll-records=…` o su variable de entorno equivalente).

### Publicar un pedido de ejemplo

Con el entorno levantado (`./run.sh up`; con `FAULT_INJECTION_ENABLED=true` si se quieren provocar fallos), publica el
evento de `contracts/examples/orders.created.v1.valid.json` (clave = `orderId`, como exige el contrato):

```sh
sh scripts/publish-sample-order.sh            # dev; también acepta `staging` y un archivo de evento propio
docker compose -p b2b-orders-dev exec kafka /opt/kafka/bin/kafka-console-consumer.sh   --bootstrap-server kafka:9092 --topic orders.processed.v1 --from-beginning --max-messages 1
```

El resultado (`APPROVED`, con las cifras del ejemplo de salida del enunciado, 2100.11 en total) aparece en
`orders.processed.v1`; los logs de `order-processor` muestran una línea por transición (`RECEIVED`, `ENRICHED`,
`DECIDED`, `PERSISTED`, `PUBLISHED`). Publicar el mismo archivo otra vez muestra la idempotencia (`DUPLICATE`, sin
segundo resultado). El script rechaza `production`. Es una ayuda manual: no forma parte del despliegue ni del *smoke
test*, que siguen sin comprobaciones funcionales.

### Verificar un pedido de extremo a extremo

1. Publica el evento (arriba) y lee el resultado en `orders.processed.v1` (o la DLT con `--topic orders.processing.dlt`;
   las cabeceras `x-*` se ven con `--property print.headers=true`).
2. MongoDB, el estado persistido del pedido (`publication.status` pasa de `PENDING` a `PUBLISHED`):

```sh
docker compose -p b2b-orders-dev exec mongodb mongosh --quiet orders --eval 'db.orders.find({_id: "ORD-MX-000147"}, {status: 1, eventVersion: 1, totals: 1, "publication.status": 1}).toArray()'
```

3. Logs: una línea JSON por transición con `event` (`RECEIVED`, `ENRICHED`, `DECIDED`, `PERSISTED`, `PUBLISHED`,
   `DLT_SENT`, `DUPLICATE`, `STALE`, `VERSION_CONFLICT`, `INVALID`), y `orderId`, `eventId`, `correlationId`,
   `partition` y `offset` en cada línea:
   `docker compose -p b2b-orders-dev logs order-processor | grep ORD-MX-000147`.
4. Si un pedido no aparece aprobado ni rechazado: [cómo investigarlo](docs/architecture-proposal.md#anexo-b--observabilidad).

### Observabilidad

`order-processor` expone **solo** `GET /health` y `GET /prometheus` (formato Prometheus; `env`, `beans` y el resto
no se exponen: lo comprueba `HealthEndpointTest`). La métrica obligatoria es `orders_publication_pending`: resultados
persistidos cuya publicación no se ha confirmado, leída de MongoDB en cada *scrape* (`NaN` si MongoDB no responde).
La regla de alerta versionada está en [`infra/observability/alerts.yml`](infra/observability/alerts.yml)
(`> 0` durante 60 s, y otra por métrica ausente o `NaN`); CI la valida con `promtool`. Las demás métricas del
Anexo B siguen siendo una propuesta (fase 5, opcional).

### Probar las APIs

Con el entorno de desarrollo levantado (`./run.sh up`):

```sh
curl -i "http://127.0.0.1:28081/products/PRD-001?market=MX"   # 200
curl -i "http://127.0.0.1:28081/products/PRD-011?market=MX"   # 404 PRODUCT_NOT_AVAILABLE_IN_MARKET (solo se vende en PE)
curl -i "http://127.0.0.1:28081/products/PRD-999?market=MX"   # 404 PRODUCT_NOT_FOUND
curl -i "http://127.0.0.1:28081/products/PRD-001?market=US"   # 400 INVALID_PARAMETER
curl -s  "http://127.0.0.1:28081/openapi.json"                # especificación generada desde el código
```

Los errores siguen RFC 9457 (`application/problem+json`) con `code`, `correlationId` y `timestamp`
([estándar común](contracts/openapi/common/problem.yaml)). Si envías `X-Correlation-Id`, vuelve en la respuesta y en
los logs; si no, se genera uno. Los datos semilla (12 productos en MX, CO y PE) están en
[`seed.go`](products-api/internal/storage/memory/seed.go). Los identificadores distinguen mayúsculas.

`clients-api` (NestJS) sigue el mismo estándar de errores y las mismas reglas de trazabilidad:

```sh
curl -i "http://127.0.0.1:28082/clients/CLI-99821"            # 200 (WHOLESALE, GENERAL, MX)
curl -i "http://127.0.0.1:28082/clients/CLI-00000"            # 404 CLIENT_NOT_FOUND
curl -i "http://127.0.0.1:28082/clients/CLI.99821"            # 400 INVALID_PARAMETER (solo letras, dígitos, - y _; 1-64)
curl -i "http://127.0.0.1:28082/nope"                         # 404 REQUEST_REJECTED: sin código de negocio
```

Los datos semilla (7 clientes, con todos los mercados, segmentos y regímenes fiscales, y uno bloqueado) están en
[`in-memory-clients.repository.ts`](clients-api/src/clients/in-memory-clients.repository.ts).

**Simulación de fallos** (RF-27), con `FAULT_INJECTION_ENABLED=true`:

| Identificador | Respuesta | Tipo de fallo para `order-processor` |
|---|---|---|
| `PRD-FAIL-503` | 503 con `Retry-After: 1` | Transitorio |
| `PRD-SLOW` | 200 tras 3 s (más que el *read timeout* de 1.5 s) | Transitorio |
| `PRD-FAIL-404-RAW` | 404 de texto plano, sin `code` del contrato | Definitivo |
| `PRD-FAIL-ENUM` | 200 con `taxCategory: LUXURY`, fuera del contrato | Definitivo |
| `CLI-FAIL-429` (`clients-api`) | 429 `RATE_LIMITED` con `Retry-After: 1` | Transitorio |
| `CLI-FAIL-400` (`clients-api`) | 400 `INVALID_PARAMETER` | Definitivo |

Con la simulación activa, `clients-api` escribe un `WARN` al arrancar y otro por cada fallo inyectado; apagada (por
defecto), esos identificadores son clientes inexistentes (404 `CLIENT_NOT_FOUND`).

## Pruebas

Todo en contenedores, sin herramientas instaladas:

```sh
./run.sh test     # Go (vet + race), NestJS (typecheck, lint, unitarias, endpoint) y Java (mvnw verify)
./run.sh openapi  # regenera contracts/openapi desde el código; revisar con git diff (ADR-003)
```

Si cambias un tipo de la API, `./run.sh test` falla hasta que exportes de nuevo la especificación con
`./run.sh openapi`: el contrato commiteado nunca se queda atrás del código.

Con las herramientas de cada lenguaje instaladas:

```sh
# products-api (Go)
cd products-api && go vet ./... && go test ./...
# con detector de carreras (necesita cgo; en Windows, dentro de un contenedor Linux). Se monta la raíz del
# repositorio porque las pruebas comparan con contracts/ (desde la raíz; en Git Bash, MSYS_NO_PATHCONV=1 evita que
# reescriba las rutas del contenedor):
MSYS_NO_PATHCONV=1 docker run --rm -v "$PWD:/src:ro" -w /src/products-api golang:1.27.4 go test -race ./...

# clients-api (NestJS)
cd clients-api && npm ci
npm run typecheck     # usa el TypeScript del proyecto (no `npx tsc`, que puede resolver otro paquete global)
npm run lint:ci       # sin --fix y con 0 avisos permitidos (el script `lint` corrige formato)
npm test              # unitarias
npm run test:e2e      # endpoint y cabeceras de seguridad con Supertest

# order-processor (Java 21, Spring Boot 3.5)
cd order-processor && ./mvnw -C verify      # Windows: mvnw.cmd -C verify; -C = checksums estrictos.
                                            # Las clases *IT (Testcontainers: Kafka, MongoDB) necesitan Docker; `./run.sh test` las omite (-DskipITs)

# despliegue completo
docker compose up -d --build --wait && sh scripts/smoke-test.sh

# política de contenedores y análisis de workflows (también en CI)
sh scripts/check-container-policy.sh
docker run --rm -v "$PWD:/repo" -w /repo rhysd/actionlint:1.7.12
docker run --rm -v "$PWD:/repo" -w /repo ghcr.io/zizmorcore/zizmor:1.33.1 --offline --config .github/zizmor.yml .github
```

El *smoke test* lanza contenedores efímeros (`busybox`) dentro de las redes de Compose. No depende de puertos del
host y funciona igual en cualquier entorno y sistema operativo. Comprueba:
- `/health` de los tres servicios;
- que la red de las APIs **no** alcanza Kafka ni MongoDB;
- los tres tópicos;
- el primario de MongoDB.

Acepta el nombre del proyecto: `sh scripts/smoke-test.sh b2b-orders-staging`. Es una verificación **no funcional**
de un despliegue: el comportamiento de las APIs lo cubre la suite QA.

### QA end-to-end

El despliegue despliega; las pruebas funcionales de punta a punta son una suite aparte (`e2e/`: TypeScript estricto,
Jest y `fetch` con *timeouts*), que se ejecuta contra un entorno ya levantado y nunca desde `deploy.sh`:

```sh
./run.sh up            # o ./run.sh staging
./run.sh e2e           # contra dev (por defecto); ./run.sh e2e staging contra staging
```

- `qa-e2e` no es un entorno: es un contenedor ejecutor de pruebas (servicio de Compose bajo `profiles: ["qa"]`; un `docker compose up` normal nunca lo
  arranca) que corre contra dev o staging, en la red `apps` de ese entorno y con el mismo endurecimiento que el resto de contenedores. **No admite
  production**: QA no se ejecuta ahí.
- Cubre `products-api` (`e2e/src/products-api`) y `clients-api` (`e2e/src/clients-api`): `GET /products/{id}` y `GET /clients/{id}` (cuerpo según contrato), `PRODUCT_NOT_FOUND`,
  `PRODUCT_NOT_AVAILABLE_IN_MARKET`, `CLIENT_NOT_FOUND`, `INVALID_PARAMETER`, `REQUEST_REJECTED` (ruta inexistente), cabeceras de seguridad y la simulación de fallos. Los
  cuerpos se validan con `ajv` contra `contracts/openapi` (la imagen incluye una copia del contrato al construirse).
- `./run.sh e2e` lee `FAULT_INJECTION_ENABLED` de los contenedores `products-api` y `clients-api` en marcha (si difieren, falla con un mensaje claro) y se lo pasa a la suite como
  `FAULT_INJECTION_EXPECTED`: con `true` espera `PRD-FAIL-503` → 503 y `CLI-FAIL-429` → 429, ambos con `Retry-After`; con `false`, 404
  `PRODUCT_NOT_FOUND` y `CLIENT_NOT_FOUND`.
- Las URL base llegan por `PRODUCTS_API_URL` y `CLIENTS_API_URL`.
- **QA es la puerta hacia production**: `./run.sh e2e staging`, si la suite pasa, marca la versión desplegada (etiquetas `staging-verified-<versión>`); el despliegue no marca. La imagen QA se construye desde `git archive HEAD` y `HEAD` debe ser la versión desplegada. En CI, el job `deployment-test` la ejecuta contra staging tras el despliegue, y el job
  `e2e suite (typecheck, lint)` revisa tipos y *lint* de la suite.

## Entornos y despliegue

Diseño en [ADR-005](docs/adr/005-simplified-local-delivery.md). Todo se despliega en el **Docker local** con
`run.sh`, sin registro de imágenes, tokens ni runner propio: cualquiera que clone el repositorio puede reproducir el
flujo completo. El CI ejecuta este mismo flujo en cada PR.

| Entorno | Comando | Proyecto de Compose | Puertos en el host |
|---|---|---|---|
| desarrollo | `./run.sh up` | `b2b-orders-dev` | 28080–28082 + Kafka 9094 + MongoDB 27017 |
| **staging** (testing) | `./run.sh staging` | `b2b-orders-staging` | 18080–18082 |
| **production** (entregable) | `./run.sh production [ref]` | `b2b-orders-production` | 8080–8082 |

```
código commiteado ──▶ ./run.sh staging ──▶ imágenes b2b-orders/<servicio>:<versión> ──▶ staging + smoke test
                                                │ ./run.sh e2e staging (QA): solo si pasa, etiqueta staging-verified-<versión>
                                                ▼
                     ./run.sh production ──▶ esas MISMAS imágenes, sin reconstruir ──▶ production
```

- **La versión es el árbol de código de git** (`git rev-parse HEAD^{tree}`), no el commit. Al integrar `release` en
  `main` se crea un commit nuevo con el mismo código, así que `./run.sh production` desde `main` encuentra las
  imágenes que pasaron staging en `release`. Si `main` tiene código distinto, se niega.
- **staging** exige un árbol de trabajo sin cambios y construye desde `git archive HEAD`: los archivos ignorados
  (`node_modules`, `target`, `.env`…) nunca entran en una imagen. **El despliegue no marca nada**: la marca la escribe QA, con `./run.sh e2e staging`. Esa orden deriva la versión de las imágenes en marcha (los cuatro servicios deben ser `b2b-orders/<servicio>:<versión>` de la misma versión) y exige que sea la de `HEAD`; construye la imagen QA desde `git archive HEAD`, borra cualquier marca anterior de esa versión y solo etiqueta si la suite pasa. `./run.sh e2e dev` nunca marca.
- **production** no construye ni prueba: despliega directamente las etiquetas `staging-verified-<versión>`.
  `[ref]` es una rama o un commit (por defecto `HEAD`).
- **Rollback automático** en los dos entornos: si un servicio no queda *healthy*, si falla el *smoke test* (salud,
  aislamiento de red, tópicos y MongoDB), si en production la simulación de fallos no está apagada (T-35) o si se
  interrumpe con Ctrl+C, se vuelven a desplegar las imágenes anteriores de los cuatro servicios. Los datos (Kafka,
  MongoDB) no se revierten.
- **El despliegue solo verifica salud e infraestructura** (el *smoke test*), más, en production, la comprobación de
  configuración de la simulación de fallos. Las pruebas funcionales son la suite QA aparte ([QA end-to-end](#qa-end-to-end)).
- Con desarrollo, staging y production a la vez, asigna 8 GB a Docker Desktop (*Settings → Resources*).

### Ramas y CI

```
feature/* ──PR──▶ release ──PR──▶ main
```

| Evento | Qué ocurre |
|---|---|
| PR hacia `release` o `main` | `ci.yml` en runners de GitHub: build, lint, pruebas, contratos, seguridad, y el flujo `./run.sh staging` → `./run.sh production`, incluida la negativa a promover código que no pasó staging |

- `release` es la rama de integración: tras integrar, `./run.sh staging` lo despliega en tu staging local.
- `main` es el entregable: se integra desde `release` después de validar staging, y se despliega con
  `./run.sh production`.
- El CI no necesita secretos y no toca ninguna máquina local. En un repositorio público los runners de GitHub son
  gratuitos.

### Al hacer público el repositorio

1. **Runner propio dado de baja** (diseño anterior, ADR-004): *Settings → Actions → Runners* debe mostrar 0
   runners, y `docker ps` no debe listar ningún contenedor `b2b-deploy-*`. Si quedara uno registrado, un PR de un
   fork con `runs-on: self-hosted` se ejecutaría en tu máquina.
2. **Sin secretos en el historial:** `docker run --rm -v "$PWD:/repo" zricethezav/gitleaks:v8.30.1 git --redact /repo`
   (también lo hace el CI en cada PR).
3. **Logs antiguos:** al hacerse público se ven los logs de ejecuciones anteriores, incluidas las de `deploy.yml`.
   Revisarlos o borrarlos en *Actions*.
4. **Paquetes de GHCR** del diseño anterior: su visibilidad es independiente de la del repositorio. Borrarlos en
   *Packages* (o confirmar que siguen privados).
5. **Protección de ramas** (*Settings → Branches*) en `release` y `main`: PR obligatorio, revisión de CODEOWNERS y
   como *required status checks* los 7 jobs de `ci.yml` (se eligen por nombre de job, no de workflow):
   `products-api (Go)`, `clients-api (NestJS)`, `e2e suite (typecheck, lint)`, `order-processor (Java)`, `contracts`, `security` y
   `deployment test (staging → production)`. Sin esto, los controles del CI son solo detectivos: un PR puede
   modificarlos.
6. ***Actions → General***:
   - *Fork pull request workflows*: **Require approval for all external contributors** (el valor por defecto solo lo
     pide a quien contribuye por primera vez).
   - *Workflow permissions*: **Read repository contents**, y desmarcar *Allow GitHub Actions to create and approve
     pull requests*.
7. ***Security***: activar *Secret scanning* con *Push protection*, *Dependabot alerts* y *security updates*, y
   *Private vulnerability reporting*.

## Uso de herramientas de IA

- **Herramienta:** Claude Code (modelos de Anthropic) como orquestador, con subagentes especializados: `developer`
  (implementa con TDD), `code-reviewer`, `security-reviewer` y `debugger`. Hay un servidor de memoria local (engram) y
  skills de estándares de código y seguridad del propio repositorio de trabajo.
- **Para qué:** redactar y editar código y pruebas de las tres piezas, la propuesta de arquitectura y los ADR;
  revisión de código y de seguridad en paralelo antes de cada integración; diagnóstico de fallos de pruebas y de CI.
- **Decisiones mías, no delegadas:** el modelo de concurrencia (ADR-001), la consistencia MongoDB-Kafka con el
  resultado embebido y `PENDING` (ADR-002), las reglas de idempotencia y de versión (propuesta §6), qué va a la DLT y
  qué se reintenta, el alcance de cada fase y el aislamiento de redes. Cada fase se integra tras revisar el diff y los
  resultados reales de las pruebas, no el resumen del agente.
- **Verificado personalmente:** las cifras del ejemplo del enunciado (2100.11) contra el resultado persistido y
  publicado; el despliegue local con `./run.sh up` y el *smoke test*; el aislamiento de red; las pruebas E2E de la fase 4
  (duplicado, conflicto, obsoleto, fallos y reanudación `PENDING`) y el orden de los logs; el análisis de CVE.
- **Sugerencia descartada:** *[por confirmar por el autor: el PDF §16 pide un ejemplo real y el historial de la
  sesión no lo registra]*. Candidatos documentados que el autor puede reclamar si fueron propuestas de un asistente:
  la colección `processed_events` previa al procesamiento y el estado `PROCESSING` con *lease* (descartados en el
  [ADR-002](docs/adr/002-persistence-publication-consistency.md)), o `StructuredTaskScope` (descartado en el
  [ADR-001](docs/adr/001-concurrency-model.md) por ser *preview* en Java 21).

> Esta sección describe el flujo de trabajo documentado en el repositorio; el autor debe revisarla y confirmarla antes
> de la defensa (cualquier parte del código debe poder explicarla y modificarla él mismo).

## Limitaciones conocidas

- **`/prometheus` comparte el puerto HTTP del servicio** (y `/health`), sin autenticación; no contiene datos de
  pedidos ni de clientes. En producción: puerto de gestión separado o red de monitoreo (T-31).
- **No hay prueba automática que mate el proceso** entre persistir y publicar; la reanudación `PENDING` se prueba
  reponiendo el estado en MongoDB y re-entregando el evento (E2E fase 4).
- **No hay suite QA que publique un pedido en Kafka y compruebe el resultado:** la suite `e2e/` (RS-10) solo ve las APIs.
  Siguiente paso: perfil `qa` con acceso controlado a la red `data`.
- **Métricas distintas de `orders_publication_pending` y Flutter** no se implementaron (opcionales).

- **Sin credenciales en local:** Kafka y MongoDB no usan autenticación ni TLS. Los puertos del host solo escuchan
  en `127.0.0.1`, pero **el límite de confianza es la red de Compose**: cualquier contenedor de la red `data`
  puede leer y escribir en Kafka y MongoDB. Por eso las APIs están en otra red. En producción: SASL_SSL o mTLS con
  ACL por tópico en Kafka, usuarios de mínimo privilegio con TLS en MongoDB, y secretos gestionados fuera del
  repositorio.
- **Un solo broker y un solo nodo de MongoDB:** factor de replicación 1. Sirve para simular el despliegue, no para
  demostrar tolerancia a la caída de un nodo.
- **Spring Boot 3.5 sin soporte *open source* desde el 2026-06-30:** el enunciado exige Spring Boot 3.x. Ver
  [riesgos residuales](docs/implementation-notes.md#5-riesgos-residuales).
- **Sin ramas protegidas mientras el repositorio sea privado (plan Free):** la disciplina del flujo
  `feature → release → main` es organizativa hasta hacerlo público y activar la protección (ver arriba).
