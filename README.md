# B2B Orders Platform

Plataforma de procesamiento de pedidos B2B para distribuidores de Latinoamérica (MX, CO, PE).

```
Kafka (orders.created.v1) → order-processor (Java 21 / Spring Boot 3)
                               ├─→ products-api (Go)
                               ├─→ clients-api (NestJS)
                               ├─→ MongoDB
                               └─→ Kafka (orders.processed.v1 | orders.processing.dlt)
```

> **Estado:** construcción incremental. Toda la topología ya se despliega en contenedores (*walking skeleton*);
> los servicios exponen por ahora solo su *healthcheck* y reciben funcionalidad fase a fase (ver
> [plan](docs/architecture-proposal.md#12-plan-de-implementación-incremental) y
> [notas de implementación](docs/implementation-notes.md)).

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
| `scripts/smoke-test.sh` | Verificación del despliegue completo |
| `docker-compose.yml` | Despliegue local completo |
| `order-processor/` | Worker y núcleo de negocio (Java 21, Spring Boot 3.5) |
| `products-api/` | Catálogo de productos (Go, `net/http`; Huma llega con el endpoint de productos, [ADR-003](docs/adr/003-openapi-generation-and-drift.md)) |
| `clients-api/` | Clientes / distribuidores (NestJS 11, TypeScript estricto) |

## Requisitos

| Herramienta | Versión | Para qué |
|---|---|---|
| Docker Desktop, o Docker Engine ≥ 28 en Linux | Compose ≥ 2.20 | Ejecutar toda la plataforma |
| Go | ≥ 1.26 (líneas con soporte de seguridad) | Desarrollo y pruebas de `products-api` fuera de contenedores |
| Node.js | 22 LTS | Desarrollo y pruebas de `clients-api` |
| JDK | 21 (compila con `release 21`; JDK superiores sirven para desarrollar) | Desarrollo y pruebas de `order-processor` |

Todo se ejecuta en contenedores; las herramientas de lenguaje solo hacen falta para desarrollar o correr pruebas
fuera de Docker. En Linux se exige Docker Engine ≥ 28: en versiones anteriores, otros equipos de la misma red
podían alcanzar puertos publicados solo en `127.0.0.1`.

## Ejecución

```sh
docker compose up -d --build --wait   # construye, despliega y espera a que todo esté healthy
sh scripts/smoke-test.sh              # verifica que el despliegue es usable; exit 0 = sano
docker compose ps                     # estado
docker compose logs -f <servicio>
docker compose down                   # detiene (conserva datos)
docker compose down -v                # detiene y borra los volúmenes de Kafka y MongoDB
```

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
| `products-api` | `http://localhost:8081` (`GET /health`) | `b2b-orders/products-api` (distroless, ~15 MB) | Esqueleto: solo *healthcheck* |
| `clients-api` | `http://localhost:8082` (`GET /health`) | `b2b-orders/clients-api` (node 22 alpine sin npm/yarn) | Esqueleto: solo *healthcheck* |
| `order-processor` | `http://localhost:8080` (`GET /health`) | `b2b-orders/order-processor` (temurin 21 JRE, ~340 MB) | Esqueleto: solo *healthcheck* |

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
| Kafka | `kafka:9092` (red `data`) | `127.0.0.1:9094` |
| MongoDB (*replica set* `rs0`, un nodo) | `mongodb://mongodb:27017/?replicaSet=rs0` | `mongodb://127.0.0.1:27017/?directConnection=true` |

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
| `PRODUCTS_API_HOST_PORT` | `8081` | Puerto de `products-api` en el host |
| `CLIENTS_API_HOST_PORT` | `8082` | Puerto de `clients-api` en el host |
| `ORDER_PROCESSOR_HOST_PORT` | `8080` | Puerto de `order-processor` en el host |

Variables de cada servicio (se fijan en `docker-compose.yml`; un valor inválido impide arrancar):

| Servicio | Variable | Por defecto | Descripción |
|---|---|---|---|
| todos | `PORT` | `8081` / `8082` / `8080` | Puerto HTTP (1–65535) |
| todos | `SHUTDOWN_TIMEOUT` | `10s` | Tiempo máximo de drenaje al apagar. En `clients-api`, segundos enteros (`10s`); al vencer, el proceso termina igualmente |

## Pruebas

```sh
# products-api (Go)
cd products-api && go vet ./... && go test ./...
# con detector de carreras (necesita cgo; en Windows, dentro de un contenedor Linux):
docker run --rm -v "$PWD:/src" -w /src golang:1.27.4 go test -race ./...

# clients-api (NestJS)
cd clients-api && npm ci
npm run typecheck     # usa el TypeScript del proyecto (no `npx tsc`, que puede resolver otro paquete global)
npm run lint:ci       # sin --fix y con 0 avisos permitidos (el script `lint` corrige formato)
npm test              # unitarias
npm run test:e2e      # endpoint y cabeceras de seguridad con Supertest

# order-processor (Java 21, Spring Boot 3.5)
cd order-processor && ./mvnw -C verify      # Windows: mvnw.cmd -C verify; -C = checksums estrictos

# despliegue completo
docker compose up -d --build --wait && sh scripts/smoke-test.sh
```

## Limitaciones conocidas

- **Sin credenciales en local:** Kafka y MongoDB no usan autenticación ni TLS. Los puertos del host solo escuchan
  en `127.0.0.1`, pero **el límite de confianza es la red de Compose**: cualquier contenedor de la red `data`
  puede leer y escribir en Kafka y MongoDB. Por eso las APIs están en otra red. En producción: SASL_SSL o mTLS con
  ACL por tópico en Kafka, usuarios de mínimo privilegio con TLS en MongoDB, y secretos gestionados fuera del
  repositorio.
- **Un solo broker y un solo nodo de MongoDB:** factor de replicación 1. Sirve para simular el despliegue, no para
  demostrar tolerancia a la caída de un nodo.
- **Spring Boot 3.5 sin soporte *open source* desde el 2026-06-30:** el enunciado exige Spring Boot 3.x. Ver
  [riesgos residuales](docs/implementation-notes.md#5-riesgos-residuales).
