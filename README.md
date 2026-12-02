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
| `infra/ci-runner/` | Runner local efímero que solo despliega ([ADR-004](docs/adr/004-ci-cd-local-deployment.md)) |
| `scripts/smoke-test.sh` | Verificación de un despliegue: salud, aislamiento de red, tópicos y MongoDB |
| `scripts/deploy.sh` | Despliegue por *digest* a staging o production, con *rollback* automático |
| `scripts/check-container-policy.sh` | Política de endurecimiento de contenedores (RS-09), ejecutada en CI |
| `docker-compose.yml` | Definición del despliegue (la que usa el CD) |
| `docker-compose.override.yml` | Solo para desarrollo manual: publica Kafka y MongoDB en el host |
| `.github/` | Workflows de CI y CD, Dependabot, CODEOWNERS, configuración de `actionlint` y `zizmor` |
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

Hay tres formas de tener la plataforma corriendo en tu Docker local:

| Forma | Cómo | Proyecto de Compose | Puertos en el host |
|---|---|---|---|
| Desarrollo manual | `docker compose up -d --build --wait` | `b2b-orders-dev` | 28080–28082 + Kafka 9094 + MongoDB 27017 |
| **staging** (rama `release`) | Automático vía CI/CD (ver [CI/CD](#cicd)) | `b2b-orders-staging` | 18080–18082 |
| **production** (rama `main`) | Automático vía CI/CD | `b2b-orders-production` | 8080–8082 |

Desarrollo manual:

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
| `products-api` | `:28081` dev · `:18081` staging · `:8081` production (`GET /health`) | `b2b-orders/products-api` (distroless, ~15 MB) | Esqueleto: solo *healthcheck* |
| `clients-api` | `:28082` dev · `:18082` staging · `:8082` production (`GET /health`) | `b2b-orders/clients-api` (node 22 alpine sin npm/yarn) | Esqueleto: solo *healthcheck* |
| `order-processor` | `:28080` dev · `:18080` staging · `:8080` production (`GET /health`) | `b2b-orders/order-processor` (temurin 21 JRE, ~340 MB) | Esqueleto: solo *healthcheck* |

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
| `PRODUCTS_API_IMAGE`, `CLIENTS_API_IMAGE`, `ORDER_PROCESSOR_IMAGE`, `KAFKA_INIT_IMAGE` | imagen local `b2b-orders/<servicio>:${APP_VERSION}` | Imagen a desplegar. `scripts/deploy.sh` exige que estén fijadas por *digest* (`…@sha256:…`) |

Variables de cada servicio (se fijan en `docker-compose.yml`; un valor inválido impide arrancar):

| Servicio | Variable | Por defecto | Descripción |
|---|---|---|---|
| todos | `PORT` | `8081` / `8082` / `8080` | Puerto HTTP dentro del contenedor (1–65535) |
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

# política de contenedores y análisis de workflows (también en CI)
sh scripts/check-container-policy.sh
docker run --rm -v "$PWD:/repo" -w /repo rhysd/actionlint:1.7.12
docker run --rm -v "$PWD:/repo" -w /repo ghcr.io/zizmorcore/zizmor:1.33.1 --offline --config .github/zizmor.yml .github
```

El *smoke test* lanza contenedores efímeros (`busybox`) dentro de las redes de Compose. No depende de puertos del
host y funciona igual desde la terminal que desde el runner. Comprueba:
- `/health` de los tres servicios;
- que la red de las APIs **no** alcanza Kafka ni MongoDB;
- los tres tópicos;
- el primario de MongoDB.

Acepta el nombre del proyecto: `sh scripts/smoke-test.sh b2b-orders-staging`.

## CI/CD

Diseño completo en [ADR-004](docs/adr/004-ci-cd-local-deployment.md). El destino es **solo el Docker local**.

```
feature/* ──PR──▶ release ──▶ CI completo ──▶ imágenes en GHCR ──▶ staging (1808x) + smoke test
                     │ PR, una vez validado en staging
                     ▼
                   main ──▶ promoción de las MISMAS imágenes ──▶ production (808x)
```

| Rama | Entorno | Qué ocurre al integrar |
|---|---|---|
| PR hacia `release` | — | `ci.yml` en runners de GitHub: build, lint, pruebas, contratos, seguridad y despliegue de prueba |
| `release` | **staging** (testing) | CI otra vez, build y publicación en GHCR, despliegue por *digest*, *smoke test*; *rollback* si algo falla. Si staging pasa, las imágenes quedan marcadas `verified-tree-<hash>` |
| `main` | **production** (entregable) | Sin pruebas ni build: despliega los *digests* `verified-tree-<hash>` de su árbol de código. Si ese código no pasó staging, el despliegue falla |

### Puesta en marcha (una vez)

1. **Rama `release`** creada a partir de `main` y subida a GitHub.
2. **Runner local**: en una terminal con `gh` autenticado y Docker Desktop abierto:

   ```sh
   # Primera vez: main aún no tiene infra/ci-runner, así que la imagen del runner sale de release
   RUNNER_SOURCE_REF=origin/release bash infra/ci-runner/run-runner.sh
   # A partir de la primera promoción a main:
   bash infra/ci-runner/run-runner.sh
   ```

   - Mientras está corriendo, cada despliegue lo atiende un contenedor nuevo que hace un solo job y desaparece.
   - La configuración del runner es de un solo uso y se pide con tu sesión de `gh`: ningún token queda en disco.
   - Si no está corriendo, el job `deploy` espera en cola.
   - **El runner solo acepta el job `deploy` de `deploy.yml` desde `release` o `main`.** Lo impone un *hook* dentro
     de su imagen, que se construye desde `origin/main` (no desde tu directorio de trabajo), así que una rama no
     puede cambiarlo.
3. **Memoria:** con staging y production a la vez, asigna 8 GB a Docker Desktop (*Settings → Resources*).
4. **Recomendado:** hacer de `release` la rama por defecto del repositorio (*Settings → General*). Así los PR y las
   actualizaciones de seguridad de Dependabot apuntan a `release` en lugar de a `main`.
5. **Migración única:** si alguna vez corriste el stack con el nombre antiguo `b2b-orders` (antes de separar los
   proyectos), detenlo con `docker compose -p b2b-orders down`. `deploy.sh` se niega a desplegar mientras siga
   activo.
6. **Prueba del runner con una rama señuelo (una vez, antes de confiar en él).**
   - Con el runner corriendo, sube una rama desechable con un workflow que apunte a `runs-on: [self-hosted,
     b2b-deploy]` y que intente sobrescribir `GITHUB_WORKFLOW_REF` y `GITHUB_JOB` en `env:`.
   - El job debe fallar en el *hook* con "Deploy runner refused this job".
   - Después borra la rama. Hasta hacer esta prueba, RS-18a se considera pendiente en el modelo de amenazas.

### Desplegar a mano (sin CI)

`scripts/deploy.sh` acepta imágenes fijadas por *digest* y hace lo mismo que el CD, incluido el *rollback*:

```sh
export PRODUCTS_API_IMAGE=ghcr.io/jmedinr/b2b-orders-platform/products-api@sha256:…   # y las otras tres
bash scripts/deploy.sh staging     # o production
```

### Límites del plan Free (repo privado)

Sin ramas protegidas, sin *environments* y sin atestaciones de artefactos. Las compensaciones están en ADR-004:
- el CI se vuelve a ejecutar antes de cada despliegue a staging;
- `main` solo despliega lo que pasó por `release`;
- el despliegue se hace por *digest*;
- hay un único colaborador.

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
- **El runner local monta el socket de Docker**, lo que equivale a root en la máquina. Es un riesgo aceptado con
  condiciones (un colaborador, solo `deploy.yml` desde `release`/`main`, runner efímero): ver ADR-004 y T-34.
- **Sin ramas protegidas en el plan Free:** un push directo a `release` o `main` desplegaría sin PR. La disciplina
  del flujo es organizativa mientras el repositorio siga en Free.
