# Notas de implementación

Registro vivo de lo que ocurrió al construir la solución frente a lo planeado en
[`architecture-proposal.md`](architecture-proposal.md). Se actualiza en cada incremento, no al final.

## 1. Diferencias entre la propuesta inicial y la implementación

| Fecha | Propuesta | Implementación | Motivo |
|---|---|---|---|
| 2026-12-02 | Fase 1 empezaba por los servicios satélite; Docker Compose llegaba al final de esa fase (§12). | Antes de la Fase 1 se construye un **esqueleto desplegable** (*walking skeleton*): Kafka, MongoDB y los tres servicios en contenedores, cada uno solo con *healthcheck*. | El equipo pidió simular el despliegue desde el principio. Cada fase siguiente añade funcionalidad sobre una topología que ya arranca, y los problemas de integración (red, puertos, orden de arranque, imágenes) aparecen el primer día en vez de al final. |
| 2026-12-02 | §3 define los campos mínimos de log (`timestamp`, `level`, `service`, `correlationId`, `message`), sin fijar nombres exactos. | Esquema JSON común y exacto en los tres servicios: `timestamp` ISO-8601, `level` en mayúsculas (`INFO`, `WARN`…), `service`, `message` (+ contexto). Go con `ReplaceAttr` de `slog`; NestJS con `ServiceJsonLogger`; Spring con `logging.structured.json.*`. | La revisión encontró tres esquemas distintos (`time`/`msg`, `timestamp` numérico con `level: log`, ECS anidado): una consulta por nivel o servicio habría necesitado tres mapeos. |
| 2026-12-02 | §3 fija `GET /health` con semántica *liveness*. | Explícito en los tres servicios. En Spring se desactivan los indicadores por defecto (`management.health.defaults.enabled=false`) para que MongoDB o Kafka no cambien su significado al añadirse. | Un fallo breve de una dependencia no debe reiniciar el servicio. La *readiness* se expondrá aparte cuando haga falta, con un **grupo de salud propio** (`management.endpoint.health.group.readiness.include=mongo,…`). Activar un indicador con `management.health.<x>.enabled=true` lo sumaría también al agregado de `/health` y volvería a mezclar ambas semánticas. |
| 2026-12-02 | El contrato `orders.created.v1` no acotaba `eventVersion`, `quantity`, `unitPrice`, ni el formato de `eventId` y `channel`. | Topes acordados con el dueño del contrato y publicados en el esquema: `eventVersion` ≤ 2³¹−1, `quantity` ≤ 1 000 000, `unitPrice` ≤ 10⁹ con 2 decimales, patrones para `eventId` y `channel`. | El modelo de amenazas mostró casos de abuso reales: una versión inflada bloquea el pedido para siempre, los totales pueden desbordar `Decimal128`, el redondeo se explota con precios de 3 o más decimales, y CRLF en `eventId` llega a logs y cabeceras. |
| 2026-12-02 | El enunciado no pide CD. | Se añade CI/CD con despliegue automático en el Docker local; sus requisitos de seguridad (RS-18a–j) entran en el alcance como **Obl. (CD)**. | Decisión del equipo para simular despliegues continuos. Un runner propio con acceso al socket de Docker equivale a root en el host, así que, si existe, sus controles son obligatorios. |
| 2026-12-02 | — | La configuración de tiempo de los tópicos (`message.timestamp.*`, T-29) se aplicará en la provisión de tópicos (fase 3), no en CI. | Es configuración del despliegue, que se versiona con la topología. |
| 2026-12-02 | `technical-leadership.md` §4: *trunk-based* hacia `main`. | Flujo `feature/*` → `release` → `main`, con dos entornos locales: **staging** (rama `release`, donde se prueba todo) y **production** (rama `main`, entregable final, solo despliega). `main` promueve las mismas imágenes de `release`, localizadas por el hash del árbol de código, y falla si no existen ([ADR-004](adr/004-ci-cd-local-deployment.md)). | Decisión del equipo: probar en un ambiente de testing antes de llegar al entregable, sin reconstruir artefactos entre uno y otro. |

## 2. Nueva evidencia o restricciones encontradas

| Fecha | Hallazgo | Consecuencia |
|---|---|---|
| 2026-12-02 | `oasdiff breaking` devuelve código 0 aunque detecte cambios incompatibles, salvo con `--fail-on ERR`. Verificado con la imagen oficial; soporta OpenAPI 3.1. | CI usa `--fail-on ERR` y casos canario ([ADR-003](adr/003-openapi-generation-and-drift.md)). |
| 2026-12-02 | El miembro del *replica set* se anuncia como `mongodb:27017`, que no resuelve desde el host. | Desde el host se conecta con `directConnection=true` (documentado en el README). |
| 2026-12-02 | `kafka-topics.sh --describe` no acepta varios `--topic`. | El script de provisión describe con un patrón (`orders\..*`). |
| 2026-12-02 | La imagen *distroless* de `products-api` no tiene shell, `curl` ni `wget`. | El binario incluye el subcomando `healthcheck`, que Compose usa como sonda. |
| 2026-12-02 | `go test -race` requiere cgo, que no está disponible en Windows sin compilador de C. | El detector de carreras se ejecuta dentro de un contenedor Linux (también en CI). |
| 2026-12-02 | Atar `http.Server.BaseContext` a la señal de apagado cancelaría las peticiones en curso al empezar el drenaje. | El contexto de las peticiones es independiente; `Shutdown` drena con su propio timeout. |
| 2026-12-02 | `nest new --strict` no activa `"strict": true` completo. | `tsconfig.json` activa `strict`, `noUncheckedIndexedAccess`, `noImplicitOverride`, `noUnused*` y más; ESLint trata `any`, promesas sin esperar y argumentos inseguros como errores. |
| 2026-12-02 | `npx tsc` resolvió un paquete `tsc` global ajeno al proyecto y falló al leer tipos modernos. | Script `npm run typecheck` con el TypeScript del proyecto; documentado en el README. |
| 2026-12-02 | El `ConsoleLogger` JSON de NestJS 11 ignora `prefix` y usa su propio esquema. | `ServiceJsonLogger` sobrescribe `getJsonLogObject` con el esquema de la plataforma. |
| 2026-12-02 | NestJS, al terminar sus *shutdown hooks*, se re-envía la señal. Node es PID 1 en el contenedor y el kernel ignora esa señal sin *handler*: el proceso solo termina si el *event loop* queda vacío. | `enableShutdownHooks(…, { useProcessExit: true })` y un temporizador que fuerza la salida al vencer `SHUTDOWN_TIMEOUT`. |
| 2026-12-02 | Spring Initializr ya no ofrece Spring Boot 3.x (solo 4.0–4.2). La última 3.x en Maven Central es 3.5.16. | `pom.xml` escrito a mano con el *parent* 3.5.16 y Maven Wrapper generado con un contenedor de Maven. Ver riesgo residual. |
| 2026-12-02 | En `logging.structured.json.rename`, la clave `@timestamp` solo se aplica entre corchetes (`"[@timestamp]"`), como toda clave de mapa con caracteres especiales en Spring. | Documentado en `application.yml`. |
| 2026-12-02 | Con el sistema de archivos de solo lectura, Tomcat necesita escribir en `/tmp`. | `tmpfs` en `/tmp` para `order-processor`, con `noexec`, `nosuid`, `nodev` y 64 MB máximo. |
| 2026-12-02 | `mvnw` se commiteó sin bit de ejecución (en Windows, Docker Desktop lo marca ejecutable y el build pasaba). En Linux o macOS el build fallaría. | Bit `+x` en git para `mvnw` y los scripts; además el Dockerfile invoca `sh ./mvnw`. |
| 2026-12-02 | La imagen `apache/kafka` usa `-Xms1G -Xmx1G` por defecto, igual al límite de 1 GB del contenedor. | `KAFKA_HEAP_OPTS=-Xms256m -Xmx512m`: el resto queda para memoria fuera del heap. |
| 2026-12-02 | Compose no admite `pids_limit` junto a `deploy.resources.limits`. | Límite de procesos en `deploy.resources.limits.pids`. |
| 2026-12-02 | El montaje de archivos del host (`./infra/...`) no funciona cuando el cliente Docker no está en la máquina del daemon (p. ej. un runner de CI en contenedor). | El script de tópicos va dentro de una imagen propia (`b2b-orders/kafka-init`). |
| 2026-12-02 | Sin `DAC_OVERRIDE`, MongoDB arranca con datos nuevos pero queda *unhealthy* tras reiniciar con datos existentes: el *healthcheck* ejecuta `mongosh` como root con `HOME=/data/db`, que pertenece al usuario `mongodb`. | Se conserva `DAC_OVERRIDE` (justificado en `docker-compose.yml`); `mongod` corre como uid 999 sin *capabilities* efectivas. |
| 2026-12-02 | Spring escribe el `timestamp` con nanosegundos; Go y NestJS, con milisegundos. | Aceptado y documentado en el README (ISO-8601 válido; los consumidores lo parsean como fecha). `LogSchemaTest` protege el esquema de Java; una mutación del renombrado lo hace fallar. |
| 2026-12-02 | Versiones fuera de soporte detectadas en la revisión de seguridad (fechas de endoflife.date): Go 1.24 (EOL 2026-02-10); Kafka 4.1 ya no está entre las últimas líneas. | Go 1.27.4 para compilar (`go 1.26` mínimo en `go.mod`), Kafka 4.3.2; imágenes fijadas a la versión de parche exacta. |
| 2026-12-02 | Plan **Free** con repo privado: sin ramas protegidas ni *rulesets*, sin *environments* y sin atestaciones de artefactos (verificado en la documentación de GitHub). | ADR-004 compensa: CI re-ejecutado antes de cada despliegue a staging, `main` solo promueve lo probado en `release`, despliegue por *digest*, supuesto de un único colaborador. |
| 2026-12-02 | El *healthcheck* de Kafka (`kafka-broker-api-versions.sh`) arrancaba una JVM que heredaba `-Xms256m` del broker. Con dos stacks en la máquina tardaba 12–18 s (timeout de 10 s), dejaba a Kafka al 100 % de CPU en reposo y lo marcaba *unhealthy*: el primer intento de *rollback* falló por eso. | Sonda TCP de 1 ms (`/dev/tcp`) y comprobación de protocolo una sola vez en `kafka-init`, que reintenta hasta que el broker responde. CPU de Kafka en reposo: de 100 % a ~3 %. El *rollback* se repitió y funcionó. |
| 2026-12-02 | La imagen oficial `actions-runner` no trae el plugin de Docker Compose y da `sudo` sin contraseña al usuario `runner`. El socket de Docker Desktop es `root:root 0660`. | Imagen propia con Compose verificado por checksum y sin `sudo`; el runner entra al socket con `--group-add 0`. |
| 2026-12-02 | `zizmor` recomienda la sintaxis `$/…` para workflows reutilizables y `actionlint` 1.7.12 la rechaza. | Se mantiene la forma documentada `./.github/workflows/ci.yml` y se desactiva esa regla en `.github/zizmor.yml`, con el motivo. |
| 2026-12-02 | `zizmor` señala la falta de *cooldown* en Dependabot. | Las actualizaciones esperan 7 días tras la publicación: las versiones maliciosas suelen retirarse antes. |
| 2026-12-02 | Docker Hub gratuito permite un solo repo privado y exigiría tokens de larga duración. | Las imágenes se publican en GHCR con el `GITHUB_TOKEN` efímero de cada ejecución. |
| 2026-12-02 | Revisión de seguridad del CI/CD: un control dentro de un workflow es solo **detectivo**, porque quien empuja una rama puede cambiar el workflow. El `grep` de `self-hosted` se esquivaba con `.yaml`, mayúsculas, listas o `fromJSON`. | Control **preventivo** en el runner: *hook* de inicio de job que solo acepta el job `deploy` de `deploy.yml` desde `release` o `main`. La imagen se construye desde `origin/main`, nunca desde el directorio de trabajo. El chequeo de CI pasa a ser una lista blanca de etiquetas de runners alojados. |
| 2026-12-02 | Revisión de código: el `grep` del CI encontraba `self-hosted` dentro del propio `ci.yml`, así que el CI habría fallado **siempre**. | Reemplazado por `scripts/check-workflow-runners.sh`, probado con el repo real y con 4 variantes maliciosas. |
| 2026-12-02 | `tree-<hash>` se publicaba antes del *smoke test* de staging: production podía recibir una imagen que había fallado en staging. | El job `verify` marca `verified-tree-<hash>` solo tras pasar staging, y `promote` solo acepta esa etiqueta. Los *digests* se validan por regex. |
| 2026-12-02 | El proyecto de desarrollo manual y production compartían nombre (`b2b-orders`), volúmenes y puertos: un `docker compose down -v` manual habría borrado production. | Proyectos `b2b-orders-dev` (puertos 2808x), `b2b-orders-staging` (1808x) y `b2b-orders-production` (808x). |
| 2026-12-02 | El *rollback* no cubría `kafka-init` (ya terminado, invisible para `compose ps`), mezclaba versiones si algún servicio estaba parado y no actuaba si se cancelaba el job. | `ps -a`, los cuatro servicios, borrado de etiquetas viejas, ninguna mezcla de versiones y `trap` de interrupción. |
| 2026-12-02 | Un `if:` de job sin función de estado lleva un `success()` implícito sobre toda la cadena de `needs`: en `release`, el job `promote` queda *skipped* y habría saltado `verify` y `cleanup` siempre, así que ninguna promoción a `main` habría funcionado. | `!cancelled()` con resultados explícitos en `verify` y `cleanup`, igual que en `deploy`. |
| 2026-12-02 | `run-runner.sh` no arrancaba en Git Bash para Windows (ruta `/c/…` pasada a `docker.exe`), no declaraba la etiqueta `self-hosted` en la configuración JIT y, ante un fallo inmediato, registraba runners en bucle. | Contexto de build desde `git archive` (sin rutas del host), etiquetas explícitas, espera tras fallos, `trap` de Ctrl+C y borrado del registro al terminar. |

## 3. Deuda técnica consciente

| Deuda | Impacto | Cómo se pagaría |
|---|---|---|
| Imágenes fijadas por versión exacta, no por *digest*. | Un tag puede re-publicarse; dos builds del mismo commit podrían diferir sin dejar traza. | Fijar `@sha256:` con Dependabot o Renovate (`pinDigests`) y escanear imágenes (`trivy image`) en CI. |
| `clients-api` usa `node:22-alpine` (sin npm/yarn/corepack, pero con shell y `wget`). | Herramientas disponibles tras una intrusión; imagen más grande que la de Go. | Runtime `gcr.io/distroless/nodejs22` con un *healthcheck* en el propio proceso. |
| `order-processor` usa el JRE completo (~340 MB, con shell y `wget`). | Igual que la anterior. | JRE recortado con `jlink` o imagen *distroless* de Java. |
| Las dependencias transitivas de `order-processor` no se analizan: osv-scanner solo ve las directas del `pom.xml`. | Un CVE en Tomcat embebido o Jackson pasaría inadvertido. | `dependency-check-maven` o `snyk test` en CI; `govulncheck` para Go. |
| Puerto de gestión de Spring compartido con el tráfico. | Si se exponen más endpoints de *actuator*, quedarían en el mismo listener. | `management.server.port` aparte (sin publicar) cuando se añadan *readiness* o métricas. |
| HSTS de `helmet` con `includeSubDomains` y `upgrade-insecure-requests`, sin efecto en HTTP local. | En producción podría romper subdominios hermanos sin TLS. | Definir HSTS en el *gateway* o *ingress* cuando exista TLS, y ajustar `helmet` en consecuencia. |
| Errores de configuración muestran el valor recibido. | Hoy solo puertos y duraciones; con URIs de MongoDB o Kafka con credenciales se filtrarían a los logs. | No repetir valores de variables sensibles en los mensajes de error al añadirlas. |
| Imágenes publicadas sin firma ni atestación (no disponibles en repos privados con Free). | La integridad se apoya en el *digest* de la misma ejecución y en la promoción por árbol de código; no hay prueba criptográfica de origen. | cosign con clave en un secreto de repositorio, o atestaciones al cambiar de plan. |
| La red `data` no es `internal`: Kafka y MongoDB tienen salida a Internet. | Un contenedor comprometido de esa red podría exfiltrar datos. | `internal: true` con una red aparte para los puertos de desarrollo. |
| El runner solo funciona mientras `run-runner.sh` está corriendo en la máquina local. | Los despliegues quedan en cola si no está. | Servicio del sistema operativo, o el runner como servicio de Compose con otro mecanismo de registro. |
| Dependabot no actualiza los `FROM ${ARG}` (`clients-api`, `order-processor`, `infra/kafka`, `infra/ci-runner`), las etiquetas interpoladas del compose, las imágenes de herramientas que se ejecutan con `docker run` en `ci.yml`, ni `busybox` del *smoke test*. Probablemente tampoco dirige a `release` sus actualizaciones de seguridad (no verificado). | Versiones que envejecen sin aviso. | `FROM` literales con *digest*, imágenes de herramientas como `uses: docker://…` o Renovate; `release` como rama por defecto del repositorio. |
| Imágenes de infraestructura (`apache/kafka`, `mongo`) y de herramientas de CI fijadas por etiqueta, no por *digest*. | Production podría ejecutar una infraestructura distinta de la probada en staging; una etiqueta comprometida podría silenciar un control de CI. | Fijar `@sha256` y mantenerlo con Dependabot o Renovate. |
| `npx -y` en el job de contratos fija el paquete principal, no sus dependencias. | Una dependencia transitiva comprometida correría en CI (sin secretos ni escritura). | `contracts/package.json` con *lockfile* y `npm ci --ignore-scripts`. |
| `osv-scanner` falla con cualquier aviso, sin umbral de severidad. | Un aviso nuevo de baja severidad bloquearía la entrega a staging sin cambios de código. | `osv-scanner.toml` con excepciones fechadas. |

## 4. Funcionalidades no terminadas

*(se completa a medida que se implementa)*

## 5. Riesgos residuales

| Riesgo | Mitigación actual |
|---|---|
| **Spring Boot 3.5 sin soporte *open source* desde el 2026-06-30** (endoflife.date; el soporte comercial llega a 2032-06-30). No habrá parches públicos de seguridad. | El enunciado exige Spring Boot 3.x. Se usa el último parche publicado (3.5.16). En producción: soporte comercial o migración planificada a Spring Boot 4. Revisar esta decisión al cerrar la prueba. |
| Kafka y MongoDB sin autenticación: el límite de confianza es la red de Compose. | Redes separadas (`data` / `apps`): solo `order-processor` alcanza Kafka y MongoDB. Lo verifica el *smoke test*. En staging y production no se publican en el host; en desarrollo manual, solo en `127.0.0.1`. |
| El runner local monta el socket de Docker: equivale a root en la máquina (T-34). | Repo privado con un colaborador, runner efímero que solo ejecuta `deploy.yml` desde `release`/`main`, sin `sudo` ni *capabilities*, build y pruebas en GitHub. Aceptado en ADR-004. |
| Sin ramas protegidas, un push directo a `release` o `main` despliega sin PR. | Disciplina organizativa; el CI se re-ejecuta antes de staging; `main` solo despliega imágenes ya probadas en `release`. |

## 6. Siguiente cambio con más tiempo

*(se completa al cerrar el alcance obligatorio)*
