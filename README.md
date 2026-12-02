# B2B Orders Platform

Plataforma de procesamiento de pedidos B2B para distribuidores de Latinoamérica (MX, CO, PE).

```
Kafka (orders.created.v1) → order-processor (Java 21 / Spring Boot 3)
                               ├─→ products-api (Go)
                               ├─→ clients-api (NestJS)
                               ├─→ MongoDB
                               └─→ Kafka (orders.processed.v1 | orders.processing.dlt)
```

> **Estado:** construcción incremental. Infraestructura local (Kafka y MongoDB) disponible; los servicios se
> incorporan fase a fase (ver [plan](docs/architecture-proposal.md#12-plan-de-implementación-incremental) y
> [notas de implementación](docs/implementation-notes.md)).

## Estructura

| Ruta | Contenido |
|---|---|
| `docs/architecture-proposal.md` | Propuesta de arquitectura (escrita antes de implementar) |
| `docs/adr/` | Architecture Decision Records |
| `docs/technical-leadership.md` | Plan de conducción para un equipo de 4 personas |
| `docs/implementation-notes.md` | Diferencias con la propuesta, deuda técnica y riesgos residuales |
| `contracts/` | Contratos: OpenAPI de las APIs internas y JSON Schemas de los eventos |
| `infra/` | Recursos de infraestructura local (provisión de tópicos) |
| `docker-compose.yml` | Despliegue local completo |
| `order-processor/` | Worker y núcleo de negocio (Java 21, Spring Boot 3, hexagonal) |
| `products-api/` | Catálogo de productos (Go, `net/http` + Huma) |
| `clients-api/` | Clientes / distribuidores (NestJS, TypeScript estricto) |

## Requisitos

| Herramienta | Versión | Para qué |
|---|---|---|
| Docker Desktop (o Docker Engine + Compose v2) | Compose ≥ 2.20 | Ejecutar toda la plataforma |
| Go | ≥ 1.22 | Desarrollo y pruebas de `products-api` fuera de contenedores |
| Node.js | 22 LTS | Desarrollo y pruebas de `clients-api` |
| JDK | 21 (compila con `release 21`; JDK superiores sirven para desarrollar) | Desarrollo y pruebas de `order-processor` |

Todo se ejecuta en contenedores; las herramientas de lenguaje solo hacen falta para desarrollar o correr pruebas
fuera de Docker.

## Ejecución

```sh
docker compose up -d --wait      # levanta todo y espera a que cada servicio esté healthy
docker compose ps                # estado
docker compose logs -f <servicio>
docker compose down              # detiene (conserva datos)
docker compose down -v           # detiene y borra los volúmenes de Kafka y MongoDB
```

Orden de arranque garantizado por *healthchecks*: `kafka` y `mongodb` → `kafka-init` (crea los tópicos y termina).

### Servicios

| Servicio | URL desde el host | Imagen | Estado |
|---|---|---|---|
| `products-api` | `http://localhost:8081` (`GET /health`) | `b2b-orders/products-api` (distroless, ~15 MB) | Esqueleto: solo *healthcheck* |
| `clients-api` | `http://localhost:8082` (`GET /health`) | `b2b-orders/clients-api` (node:22-alpine, ~265 MB) | Esqueleto: solo *healthcheck* |
| `order-processor` | `http://localhost:8080` (`GET /health`) | `b2b-orders/order-processor` (temurin 21 JRE, ~340 MB) | Esqueleto: solo *healthcheck* |

Orden de despliegue: `kafka`, `mongodb` → `kafka-init`, `products-api`, `clients-api` → `order-processor`, que
arranca solo cuando todas sus dependencias están listas.

Verificación del despliegue completo:

```sh
sh scripts/smoke-test.sh   # health de los 3 servicios, tópicos y primario de MongoDB; exit 0 = despliegue sano
```

Todos los servicios se despliegan con el mismo endurecimiento:
- usuario no root, sistema de archivos de solo lectura, sin *capabilities* y `no-new-privileges`;
- límites de CPU y memoria, y rotación de logs;
- apagado controlado: `stop_grace_period` es mayor que el timeout de drenaje del servicio.

Para reconstruir y redesplegar un servicio tras un cambio, como en un despliegue real:

```sh
docker compose up -d --build --wait products-api
```

### Infraestructura local

| Componente | Desde otros contenedores | Desde el host |
|---|---|---|
| Kafka | `kafka:9092` | `localhost:9094` |
| MongoDB (*replica set* `rs0`, un nodo) | `mongodb://mongodb:27017/?replicaSet=rs0` | `mongodb://localhost:27017/?directConnection=true` |

- **MongoDB** corre como *replica set* de un nodo porque el diseño escribe con `writeConcern: majority`
  ([ADR-002](docs/adr/002-persistence-publication-consistency.md)). Desde el host se usa `directConnection=true`:
  el miembro se anuncia como `mongodb:27017`, un nombre que solo resuelve dentro de la red de Compose.
- **Tópicos:** se crean de forma explícita (la autocreación del broker está desactivada) con 3 particiones:

| Tópico | Retención |
|---|---|
| `orders.created.v1` | 7 días |
| `orders.processed.v1` | 7 días |
| `orders.processing.dlt` | 14 días (tiempo para diagnosticar y hacer *replay*) |

Verificación rápida:

```sh
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --describe --topic 'orders\..*'
docker compose exec mongodb mongosh --quiet --eval 'rs.status().members.map(m => m.name + " " + m.stateStr)'
```

> En Git Bash para Windows, antepón `MSYS_NO_PATHCONV=1` a los comandos con rutas absolutas del contenedor
> (`/opt/...`); si no, Git Bash las convierte en rutas de Windows.

## Configuración

Los valores por defecto están en `docker-compose.yml`. Para cambiarlos, copia `.env.example` a `.env` (ignorado por
git). Ningún valor es sensible.

| Variable | Por defecto | Descripción |
|---|---|---|
| `KAFKA_VERSION` | `4.1.1` | Imagen `apache/kafka` (KRaft, sin ZooKeeper) |
| `MONGO_VERSION` | `8.0` | Imagen `mongo` |
| `KAFKA_HOST_PORT` | `9094` | Puerto de Kafka en el host |
| `MONGO_HOST_PORT` | `27017` | Puerto de MongoDB en el host |
| `TOPIC_PARTITIONS` | `3` | Particiones de cada tópico |
| `APP_VERSION` | `dev` | Etiqueta de las imágenes de los servicios |
| `PRODUCTS_API_HOST_PORT` | `8081` | Puerto de `products-api` en el host |
| `CLIENTS_API_HOST_PORT` | `8082` | Puerto de `clients-api` en el host |
| `ORDER_PROCESSOR_HOST_PORT` | `8080` | Puerto de `order-processor` en el host |

Variables de cada servicio (se fijan en `docker-compose.yml`):

| Servicio | Variable | Por defecto | Descripción |
|---|---|---|---|
| `products-api` | `PORT` | `8081` | Puerto HTTP |
| `products-api` | `SHUTDOWN_TIMEOUT` | `10s` | Tiempo máximo para drenar conexiones al apagar |
| `clients-api` | `PORT` | `8082` | Puerto HTTP (entero entre 1 y 65535; un valor inválido impide arrancar) |
| `clients-api` | `NODE_ENV` | `production` | Modo de ejecución de Node.js |
| `order-processor` | `PORT` | `8080` | Puerto HTTP |
| `order-processor` | `SHUTDOWN_TIMEOUT` | `10s` | Tiempo máximo de cada fase del apagado controlado |

## Pruebas

```sh
# products-api (Go)
cd products-api && go vet ./... && go test ./...
# con detector de carreras (necesita cgo; en Windows, dentro de un contenedor Linux):
docker run --rm -v "$PWD:/src" -w /src golang:1.24 go test -race ./...

# clients-api (NestJS)
cd clients-api && npm ci
npm run typecheck     # usa el TypeScript del proyecto (no `npx tsc`, que puede resolver otro paquete global)
npm run lint
npm test              # unitarias
npm run test:e2e      # endpoint con Supertest

# order-processor (Java 21, Spring Boot 3.5)
cd order-processor && ./mvnw verify      # Windows: mvnw.cmd verify
```

## Limitaciones conocidas

- **Sin credenciales en local:** Kafka y MongoDB no usan autenticación ni TLS. Los puertos solo escuchan en
  `127.0.0.1`. En producción: SASL/TLS en Kafka, usuarios con mínimo privilegio en MongoDB y secretos gestionados
  fuera del repositorio.
- **Un solo broker y un solo nodo de MongoDB:** factor de replicación 1. Sirve para simular el despliegue, no para
  demostrar tolerancia a la caída de un nodo.
