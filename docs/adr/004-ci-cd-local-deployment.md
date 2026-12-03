# ADR-004: CI/CD con GitHub Actions y despliegue automático en el Docker local

- **Estado:** Reemplazado por [ADR-005](005-simplified-local-delivery.md) el 2026-12-02. Se conserva como registro de la decisión anterior y de por qué se abandonó.
- **Fecha:** 2026-12-02
- **Ámbito:** repositorio, pipeline y máquina local de despliegue

## Contexto

El equipo quiere que cada cambio se pruebe y se **despliegue solo en el Docker local**, sin pasos manuales. No hay
entorno en la nube: el destino es Docker Desktop en la máquina del desarrollador.

El [modelo de amenazas](../requirements-and-threat-model.md) fija los controles (RS-05, RS-09, RS-11, RS-17,
RS-18a–j; amenazas T-19 a T-21 y T-32 a T-34). Restricciones verificadas en la documentación de GitHub
(2026-12-02), con el repositorio **privado** en una cuenta personal **Free**:

| Funcionalidad | En repo privado con Free |
|---|---|
| Runners alojados por GitHub, `GITHUB_TOKEN`, secretos de repositorio | Sí |
| *Environments* y sus secretos | **No** (requiere Pro, Team o Enterprise) |
| Ramas protegidas y *rulesets* | **No** (requiere Pro, Team o Enterprise) |
| Atestaciones de artefactos (`attest-build-provenance`) | **No** (requiere Enterprise Cloud) |
| GHCR (registro de contenedores) | Sí; el almacenamiento de imágenes es gratuito por ahora |
| *Runner groups* | No (solo organizaciones) |

## Alternativas consideradas

| Alternativa | Evaluación |
|---|---|
| Jenkins en Docker | Servidor pesado (JVM, plugins); duplicaría en Groovy el CI que ya vive en GitHub |
| Argo CD + Kubernetes local | GitOps real, pero cambia el destino de Compose a Kubernetes; demasiado para "desplegar en el Docker local" |
| `docker compose watch` | Ciclo rápido al programar, pero no corre en los push ni sustituye al CI; se puede usar además |
| Un solo runner propio para todo (build, pruebas, despliegue) | Cualquier rama ejecutaría código con el socket de Docker (CA-16, T-34) |
| Runner propio con Docker-in-Docker | Aísla el host, pero los servicios vivirían dentro de otro daemon y no en el Docker Desktop del desarrollador, que es justo el objetivo |
| Build en el runner propio, sin registro | Más simple, pero lo desplegado no sería el artefacto que se probó, y el runner necesitaría compilar |
| Docker Hub en lugar de GHCR | El plan gratuito permite un solo repo privado y exige tokens de larga duración |
| **CI en runners de GitHub + imágenes en GHCR + runner propio efímero que solo despliega por *digest*** | **Elegida** |

## Decisión

### 1. Ramas y entornos: `release` prueba, `main` entrega

```
feature/* ──PR──▶ release ──▶ CI completo ──▶ build + GHCR ──▶ staging (b2b-orders-staging, 1808x)
                                                   + smoke test; si pasa: etiqueta verified-tree-<hash>
                     │ PR, una vez validado en staging
                     ▼
                   main ──▶ promoción de los digests verified-tree-<hash> ──▶ production (b2b-orders-production, 808x)
```

| Entorno | Rama | Proyecto de Compose | Puertos | Pruebas | Imágenes |
|---|---|---|---|---|---|
| desarrollo manual | — | `b2b-orders-dev` | 28080–28082 (+ Kafka 9094, MongoDB 27017) | Las del desarrollador | Construidas en local |
| **staging** (testing) | `release` | `b2b-orders-staging` | 18080–18082 | Todas: CI completo antes de publicar y *smoke test* tras desplegar | Se construyen y se publican en GHCR |
| **production** (entregable) | `main` | `b2b-orders-production` | 8080–8082 | Ninguna: solo despliega lo que pasó staging | Se **promueven** las de `release` |

Los tres entornos tienen proyectos, volúmenes y puertos distintos. Un `docker compose up` o `down -v` manual nunca
toca staging ni production.

- **Promoción de lo verificado.** El job `publish` etiqueta cada imagen con el hash del árbol de código
  (`git rev-parse HEAD^{tree}`). Solo **después** de que staging pase *healthchecks* y *smoke test*, el job `verify`
  añade la etiqueta `verified-tree-<hash>` a esos mismos *digests*.
- `main` resuelve únicamente `verified-tree-<hash>` para su árbol. Si ese código nunca pasó staging, o staging
  falló, no hay etiqueta y el despliegue **falla a propósito**.
- **Por qué el CI corre otra vez antes de staging.** Sin ramas protegidas (plan Free) se podría integrar un PR con
  el CI en rojo. Re-ejecutar el CI como primer paso del despliegue de staging garantiza que nada llega al ambiente
  de testing sin pruebas en verde.
- **Recursos.** Dos entornos completos a la vez necesitan unos 3–4 GB. Se recomienda asignar 8 GB a Docker Desktop.

### 1.1 Workflows

| Workflow | Disparador | Dónde corre | Qué hace |
|---|---|---|---|
| `ci.yml` | `pull_request` hacia `release`; reutilizado por `deploy.yml` | Runners alojados por GitHub | Build, lint, typecheck y pruebas de los tres servicios; contratos; seguridad (gitleaks, `osv-scanner`, `govulncheck`, `npm audit`, `hadolint`, política de contenedores, `actionlint`, `zizmor`, chequeo de runners); despliegue completo de prueba con *smoke test* |
| `deploy.yml` | `push` a `release` o `main` | `ci`, `publish`, `verify`, `promote`, `cleanup`: runners de GitHub. `deploy`: runner propio (etiqueta `b2b-deploy`) | `release`: CI → `publish` → `deploy` staging → `verify` → `cleanup` (conserva 30 versiones). `main`: `promote` (busca `verified-tree-<hash>`) → `deploy` production |

### 2. Integridad del artefacto (RS-18h adaptado al plan)

- Las atestaciones de GitHub no existen en repos privados sin Enterprise.
- **Staging** despliega el **digest de contenido** devuelto por `publish` en **la misma ejecución**. El runner no
  puede recibir una imagen distinta de la construida, aunque otra ejecución suba la misma etiqueta.
- **Production** despliega los *digests* que `verify` marcó tras pasar staging. El *digest* se valida con
  `^sha256:[0-9a-f]{64}$` en `promote` y en `deploy.sh`.
- **Límite conocido:** las etiquetas de GHCR son mutables para quien tiene escritura en el repositorio. Alguien con
  escritura podría reescribir `verified-tree-<hash>`. Es riesgo residual bajo el supuesto de un único colaborador
  (RS-18c).
- **Evolución:** firma con cosign (clave en un secreto de repositorio) verificada en `promote`, o atestaciones al
  pasar a un plan que las incluya.

### 3. Runner propio efímero, deploy-only, sin credenciales persistentes (RS-18a, RS-18d)

- **Imagen:** `b2b-orders/ci-runner`, a partir de la imagen oficial `ghcr.io/actions/actions-runner` (versión
  fijada), con el plugin de Docker Compose verificado por checksum. Se le quita el `sudo` sin contraseña que trae
  la imagen oficial.
- **Control preventivo:** un *hook* de inicio de job (`ACTIONS_RUNNER_HOOK_JOB_STARTED`, archivo de root y de solo
  lectura en la imagen) **rechaza cualquier job** que no cumpla todo esto:
  - repositorio `jmedinr/b2b-orders-platform`;
  - workflow `.github/workflows/deploy.yml` en `refs/heads/release` o `refs/heads/main`;
  - evento `push`;
  - job `deploy`.
- **El *hook* no se puede cambiar desde una rama.** `run-runner.sh` construye la imagen a partir de
  `origin/main:infra/ci-runner` con `git archive`, nunca desde el directorio de trabajo.
  - Probado con una matriz de entornos simulados: acepta `release` y `main`; rechaza otra rama, otro workflow, otro
    evento, otro job, otro repositorio y el entorno vacío.
  - Pendiente: confirmar en el primer job real que GitHub expone esas variables al *hook*.
- **Control detectivo:** `scripts/check-workflow-runners.sh` en CI exige que, fuera de `deploy.yml`, todo `runs-on`
  sea una etiqueta literal de runner alojado y que no se llamen workflows reutilizables de otros repositorios.
  Avisa pronto en los PR, pero no impide nada por sí solo.
- **Arranque:** `infra/ci-runner/run-runner.sh` corre en la máquina local y repite este ciclo:
  1. con la sesión de `gh` del desarrollador, pide una **configuración JIT** de un solo uso con las etiquetas
     `self-hosted` y `b2b-deploy`;
  2. lanza un contenedor nuevo (`docker run --rm`) que ejecuta **un único job** y desaparece;
  3. elimina el registro del runner, por si nunca llegó a recibir un job.
- **Credenciales:** el token de `gh` no sale del *keyring* del desarrollador. La configuración JIT es de un solo
  uso y caduca con el job. Mientras el contenedor vive, es visible en sus argumentos.
- **Aislamiento entre jobs:** cada job usa un contenedor nuevo, sin *capabilities*, con `no-new-privileges` y con
  límites de memoria y procesos.

### 4. Acceso al Docker local (RS-18e)

- El contenedor del runner monta el **socket de Docker del host**, para que los servicios aparezcan en el Docker
  Desktop del desarrollador. **Eso equivale a root en la máquina**: en Docker Desktop permite incluso montar los
  discos del host.
- En Docker Desktop el socket es `root:root 0660`, así que el usuario `runner` (uid 1001) entra con
  `--group-add 0`. No añade poder respecto al socket.
- Se acepta como riesgo (T-34, §7.4 del modelo) solo bajo estas condiciones:
  - repositorio privado con un único colaborador con escritura (RS-18c);
  - el *hook* limita el runner al job `deploy` de `deploy.yml` desde `release` o `main`;
  - el runner es efímero;
  - el job solo ejecuta `scripts/deploy.sh` y `scripts/smoke-test.sh`, revisados en el PR.

### 5. Sin *environments* ni ramas protegidas (RS-18b, RS-18i)

- El plan Free no los ofrece en repos privados. El control equivalente es organizativo: **un único colaborador,
  todo cambio por PR revisado** (código y seguridad), y CODEOWNERS como documentación de responsables.
- **Lo que no se puede impedir:** un push directo a `release` o `main` que edite `deploy.yml`. Pasaría el *hook*
  (el workflow y la rama son los permitidos). La comprobación de "nada llega a `main` sin pasar staging" protege
  contra errores, no contra alguien con escritura que decida saltársela.
- El despliegue no necesita secretos propios. Solo usa el `GITHUB_TOKEN` efímero con `packages: read` para
  descargar de GHCR.
- **Si entra otro colaborador o se pasa a Pro:** *ruleset* en `release` y `main` con checks obligatorios, y
  `environment: production`.

### 6. Seguridad de los workflows (RS-18f, RS-18g)

- `permissions: {}` a nivel de workflow y permisos mínimos por job: `contents: read`; `packages: write` solo en
  `publish`, `verify` y `cleanup`, todos en runners de GitHub.
- `actions/checkout` con `persist-credentials: false`.
- Acciones de terceros fijadas por SHA completo y actualizadas por Dependabot (7 días de *cooldown*).
- Sin `pull_request_target` ni expresiones `${{ … }}` de datos controlables dentro de `run:`.
- `zizmor`, `actionlint` y el chequeo de runners en CI.

### 7. Despliegue reversible y auditable (RS-18j)

- `scripts/deploy.sh` guarda las imágenes desplegadas de **los cuatro servicios**, incluidos `kafka-init` y los
  contenedores parados, como `rollback-<proyecto>`, tras borrar las etiquetas anteriores.
- Despliega las nuevas por *digest* con `docker compose up --wait`. En staging, después ejecuta el *smoke test*.
- **Rollback:** si los *healthchecks* o el *smoke test* fallan, o el job se interrumpe, vuelve a las imágenes
  anteriores y termina en error.
  - Si no había un despliegue anterior completo, no mezcla versiones: deja el entorno como está y lo informa.
  - Los datos (MongoDB, Kafka) no se revierten.
  - Verificado el 2026-12-02 con imágenes rotas en staging (`products-api` y `kafka-init`).
  - **Al cancelar un job, el rollback es *best effort*:** bash ejecuta el `trap` cuando termina el `compose up` en
    curso, y GitHub mata un job cancelado en unos segundos, antes de que un rollback con `--wait` termine. Tras una
    cancelación conviene revisar el entorno a mano.
- Si el stack antiguo `b2b-orders` (de antes de separar los proyectos) sigue corriendo, `deploy.sh` se niega a
  desplegar e indica cómo detenerlo, en vez de chocar con los puertos 808x.
- El log del job registra quién, qué commit y qué *digests*: es el rastro de auditoría.
- `concurrency` serializa los despliegues por rama sin interrumpir el que está en curso. GitHub mantiene como
  máximo una ejecución pendiente por grupo: con varios push seguidos, las intermedias se cancelan y solo se
  despliega la última.

### 8. Superficie del despliegue local (RS-10)

- Los puertos de Kafka y MongoDB en el host viven en `docker-compose.override.yml`, que Compose solo carga en el
  desarrollo manual (`b2b-orders-dev`).
- Los despliegues usan únicamente `docker-compose.yml`, sin infraestructura expuesta en el host.
- El *smoke test* verifica salud y aislamiento desde contenedores efímeros dentro de las redes de Compose, sin
  depender de puertos del host.

## Consecuencias

**Positivas**

- Cada merge a `release` queda probado y desplegado en staging; cada merge a `main`, desplegado en production, sin
  intervención. Los fallos revierten solos.
- Production solo recibe *digests* que pasaron staging: los marca `verify` tras el *smoke test*.
- El código de ramas no confiables nunca toca la máquina local: build y pruebas corren en GitHub, y el *hook* del
  runner rechaza cualquier otro job.
- Ninguna credencial persistente en disco ni en el repositorio.

**Negativas / aceptadas**

- El socket del host equivale a root (T-34, residual A, aceptado con las condiciones del punto 4).
- Sin ramas protegidas, un push directo a `release` o `main` desplegaría sin PR, incluso editando `deploy.yml`.
  Se mitiga con la disciplina del único colaborador y se revisa si cambia el equipo.
- Las etiquetas de GHCR son mutables para quien tiene escritura (punto 2).
- El runner solo despliega mientras `run-runner.sh` está corriendo en la máquina local. Si no lo está, el job
  `deploy` queda en cola.
- Si se acumulan más de 30 versiones en `release` sin promover, `cleanup` podría borrar la imagen verificada
  pendiente. La promoción fallaría de forma cerrada; habría que volver a pasar por `release`.

## Condiciones para revisar esta decisión

- Entra otro colaborador con escritura, o se cambia a Pro u organización: *ruleset*, *environment*, *runner group*.
- Se necesita desplegar fuera de la máquina local: registro y orquestador del entorno destino; firma y atestación
  obligatorias.
- GHCR empieza a facturar el almacenamiento de imágenes: registro local (`registry:2`) o build en el runner, con
  firma.
