# ADR-004: CI/CD con GitHub Actions y despliegue automático en el Docker local

- **Estado:** Aceptado
- **Fecha:** 2026-12-02
- **Ámbito:** repositorio, pipeline y máquina local de despliegue

## Contexto

El equipo quiere que cada cambio integrado en `main` se pruebe y se **despliegue solo en el Docker local**, sin
pasos manuales. No hay entorno en la nube: el destino es Docker Desktop en la máquina del desarrollador.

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
| **CI en runners de GitHub + imágenes en GHCR + runner propio efímero que solo despliega por *digest*** | **Elegida** |

## Decisión

### 1. Ramas y entornos: `release` prueba, `main` entrega

```
feature/* ──PR──▶ release ──▶ CI completo ──▶ build + GHCR ──▶ staging (b2b-orders-staging, puertos 1808x)
                                                                + smoke test + rollback si falla
                     │ PR, una vez validado en staging
                     ▼
                   main ──▶ promoción de las MISMAS imágenes ──▶ production (b2b-orders, puertos 808x)
```

| Rama | Entorno local | Pruebas | Imágenes |
|---|---|---|---|
| `release` | **staging**: ambiente de testing (proyecto `b2b-orders-staging`, puertos 18080–18082) | Todas: CI completo antes de publicar y *smoke test* tras desplegar | Se construyen y se publican en GHCR |
| `main` | **production**: entregable final (proyecto `b2b-orders`, puertos 8080–8082) | Ninguna: solo despliega lo que ya pasó por `release` | No se construyen: se **promueven** las de `release` |

- **Promoción del mismo artefacto.** Cada imagen se etiqueta con el hash del árbol de código
  (`git rev-parse HEAD^{tree}`). Al integrar `release` en `main`, el árbol es idéntico, así que `main` encuentra
  las imágenes ya probadas y despliega sus *digests*. Si `main` contiene código que nunca pasó por `release`, no
  hay imágenes para su árbol y el despliegue **falla a propósito**: el flujo no se puede saltar.
- **Por qué el CI corre otra vez antes de staging.** Sin ramas protegidas (plan Free) se podría integrar un PR con
  el CI en rojo. Re-ejecutar el CI como primer paso del despliegue de staging garantiza que nada llega al ambiente
  de testing sin pruebas en verde.
- **Recursos.** Los dos entornos completos a la vez necesitan unos 3–4 GB. Se recomienda asignar 8 GB a Docker
  Desktop.

### 1.1 Workflows

| Workflow | Disparador | Dónde corre | Qué hace |
|---|---|---|---|
| `ci.yml` | `pull_request` hacia `release`; reutilizado por `deploy.yml` | Runners alojados por GitHub | Build, lint, typecheck y pruebas de los tres servicios; contratos; seguridad (gitleaks, `osv-scanner`, `govulncheck`, `npm audit`, `hadolint`, política de contenedores, `actionlint`, `zizmor`); despliegue completo de prueba con *smoke test* |
| `deploy.yml` | `push` a `release` o `main` | `ci`, `publish`, `promote`, `cleanup`: runners de GitHub. `deploy`: runner propio (etiqueta `b2b-deploy`) | `release`: CI → `publish` (build y GHCR) → `deploy` staging → `cleanup` (conserva 10 versiones). `main`: `promote` (busca los *digests* del árbol) → `deploy` production |

Ningún otro workflow puede usar `self-hosted`. Lo verifica un job de `ci.yml` (RS-18a).

### 2. Integridad del artefacto (RS-18h adaptado al plan)

- Las atestaciones de GitHub no existen en repos privados sin Enterprise. Se usa en su lugar el **digest de
  contenido** que devuelve el job `publish` de **la misma ejecución**.
- El job `deploy` despliega `imagen@sha256:…`, sin `build:` ni etiquetas mutables. Como el *digest* identifica el
  contenido, el runner no puede recibir una imagen distinta de la publicada, aunque otra ejecución haya subido
  la misma etiqueta.
- **Evolución:** firma con cosign (clave en un secreto de repositorio) o atestaciones al pasar a un plan que las
  incluya.

### 3. Runner propio efímero, sin credenciales persistentes (RS-18d)

- **Imagen:** `b2b-orders/ci-runner`, a partir de la imagen oficial `ghcr.io/actions/actions-runner` (versión
  fijada), con el plugin de Docker Compose verificado por checksum. Se le quita el `sudo` sin contraseña que trae
  la imagen oficial, y el contenedor corre sin *capabilities* y con `no-new-privileges`.
- **Arranque:** el script `infra/ci-runner/run-runner.sh` corre en la máquina local y repite este ciclo:
  1. con la sesión de `gh` del desarrollador, pide a la API una **configuración JIT** de un solo uso (runner
     efímero con la etiqueta `b2b-deploy`);
  2. lanza un contenedor nuevo (`docker run --rm`) que ejecuta **un único job** y desaparece.
- **Credenciales:** el token de `gh` no sale del *keyring* del desarrollador. La configuración JIT caduca con el
  job. No hay `.env` con tokens ni credenciales del runner en disco.
- **Aislamiento entre jobs:** cada job usa un contenedor nuevo, así que no hereda workspace, caché ni sesión de
  Docker del anterior.

### 4. Acceso al Docker local (RS-18e)

- El contenedor del runner monta el **socket de Docker del host**, para que los servicios aparezcan en el Docker
  Desktop del desarrollador. **Eso equivale a root en la máquina.**
- En Docker Desktop el socket es `root:root 0660`, así que el usuario `runner` (uid 1001) entra con
  `--group-add 0`. No añade poder respecto al socket, que ya es equivalente a root.
- Se acepta como riesgo (T-34, §7.4 del modelo) solo bajo estas condiciones:
  - repositorio privado con un único colaborador con escritura (RS-18c);
  - el runner solo ejecuta `deploy.yml` desde `main`;
  - el runner es efímero;
  - el job no ejecuta código del repositorio salvo `scripts/deploy.sh` y `scripts/smoke-test.sh`, ya revisados en el PR.

### 5. Sin *environments* ni ramas protegidas (RS-18b, RS-18i)

- El plan Free no los ofrece en repos privados. El control equivalente es organizativo: **un único colaborador,
  todo cambio por PR revisado** (código y seguridad), y CODEOWNERS como documentación de responsables.
- El despliegue no necesita secretos propios. Solo usa el `GITHUB_TOKEN` efímero con `packages: read` para
  descargar de GHCR.
- **Si entra otro colaborador o se pasa a Pro:** *ruleset* en `main` con checks obligatorios y
  `environment: production`.

### 6. Seguridad de los workflows (RS-18f, RS-18g)

- `permissions: {}` a nivel de workflow y permisos mínimos por job: `contents: read`; `packages: write` solo en
  `publish`.
- `actions/checkout` con `persist-credentials: false`.
- Acciones de terceros fijadas por SHA completo y actualizadas por Dependabot.
- Sin `pull_request_target` ni expresiones `${{ … }}` de datos controlables dentro de `run:`.
- `zizmor` y `actionlint` en CI.

### 7. Despliegue reversible y auditable (RS-18j)

- `scripts/deploy.sh` etiqueta las imágenes en ejecución como `rollback-<proyecto>` y despliega las nuevas por
  *digest* con `docker compose up --wait`. En staging, después ejecuta el *smoke test*.
- Si los *healthchecks* o el *smoke test* fallan, vuelve a las imágenes anteriores y el job termina en error.
  Verificado el 2026-12-02 con una imagen rota desplegada en staging: el *rollback* restauró el servicio y el
  *smoke test* volvió a pasar.
- El log del job registra quién, qué commit y qué *digests*: es el rastro de auditoría.
- `concurrency` serializa los despliegues sin cancelar el que está en curso.

### 8. Superficie del despliegue local (RS-10)

- Los puertos de Kafka y MongoDB en el host pasan a `docker-compose.override.yml`. Compose lo carga solo en el
  desarrollo manual.
- El despliegue automático usa únicamente `docker-compose.yml`, sin infraestructura expuesta en el host.
- El *smoke test* verifica salud y aislamiento desde contenedores efímeros dentro de las redes de Compose, sin
  depender de puertos del host. Así funciona igual desde la terminal y desde el runner.

## Consecuencias

**Positivas**

- Cada merge a `release` queda probado y desplegado en staging; cada merge a `main`, desplegado en production, sin
  intervención. Los fallos revierten solos.
- Lo desplegado en production es exactamente lo que se probó en staging (mismo *digest*), y no se puede llegar a
  `main` sin pasar por `release`.
- El código de ramas no confiables nunca toca la máquina local: build y pruebas corren en GitHub.
- Ninguna credencial persistente en disco ni en el repositorio.

**Negativas / aceptadas**

- El socket del host equivale a root (T-34, residual A, aceptado con las condiciones del punto 4).
- Sin ramas protegidas, un push directo a `main` desplegaría sin pasar por PR. Se mitiga con la disciplina del
  único colaborador y se revisa si cambia el equipo.
- El runner solo despliega mientras el script `run-runner.sh` está corriendo en la máquina local. Si no lo está,
  el job `deploy` queda en cola hasta que arranque.
- Las imágenes viajan por GHCR: requiere conexión y depende de la política de almacenamiento de GitHub. Se
  limpian las versiones antiguas.

## Condiciones para revisar esta decisión

- Entra otro colaborador con escritura, o se cambia a Pro u organización: *ruleset*, *environment*, *runner group*.
- Se necesita desplegar fuera de la máquina local: registro y orquestador del entorno destino; firma y atestación
  obligatorias.
- GHCR empieza a facturar el almacenamiento de imágenes: registro local (`registry:2`) o build en el runner, con
  firma.
