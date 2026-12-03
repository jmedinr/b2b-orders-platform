# ADR-005: Entrega local con `run.sh` y CI solo en runners de GitHub

- **Estado:** Aceptado. Reemplaza a [ADR-004](004-ci-cd-local-deployment.md).
- **Fecha:** 2026-12-02
- **Ámbito:** repositorio, pipeline y despliegue local

## Contexto

ADR-004 automatizaba el despliegue al Docker local con un runner propio de GitHub Actions: imágenes en GHCR,
promoción por *digest*, un *hook* que solo admitía el job de despliegue y un runner efímero con el socket de Docker.
Funcionaba, pero en la primera ejecución real quedó claro su coste:

- **Solo servía al dueño del repositorio.** El runner está atado a una cuenta y a una máquina. Un evaluador que
  clona el repositorio no puede usarlo, y es justo quien más necesita ejecutar el proyecto con facilidad.
- **Es incompatible con un repositorio público**, que es como se entregará. GitHub desaconseja runners propios en
  repositorios públicos, porque cualquiera puede abrir un PR que intente ejecutar código en ellos.
- **Concentraba el riesgo más alto del modelo de amenazas** (T-34: el socket de Docker equivale a root en la
  máquina) y la mayor parte de los controles (RS-18a, d, e, h, j).
- **Concentraba los fallos:** el primer despliegue real se rechazó porque el *hook* llegó con finales de línea de
  Windows (ver [notas de implementación](../implementation-notes.md)). Cada pieza extra (JIT, GHCR, `verify`,
  `promote`) es otra cosa que puede fallar y que hay que explicar.

Lo que sí aporta valor a cualquiera: que cada cambio pase un CI completo, y poder reproducir en local el flujo
staging → production con *smoke test* y *rollback*.

## Alternativas consideradas

| Alternativa | Por qué no |
|---|---|
| Mantener ADR-004 | El evaluador no puede usarlo y hay que apagarlo al publicar. Mucha superficie para un beneficio que solo recibe una persona |
| ADR-004 + `run.sh` en paralelo | Dos caminos de despliegue que mantener, documentar y modelar en amenazas |
| Jenkins o Argo CD en contenedores | Más infraestructura que operar para el mismo resultado; Argo CD está pensado para Kubernetes |
| **CI en runners de GitHub + `run.sh` local** | **Elegida:** todo lo valioso se conserva y cualquiera lo puede ejecutar con solo Docker |

## Decisión

### 1. CI en runners alojados por GitHub, sin secretos

`ci.yml` corre en cada PR hacia `release` o `main` (sobre el commit de merge resultante): build, lint, pruebas, contratos,
seguridad (gitleaks, osv-scanner, hadolint, zizmor, shellcheck, política de contenedores) y el mismo flujo de
entrega que se usa en local: `./run.sh staging` → `./run.sh production`, más la negativa a promover código que no
pasó staging. Así el CI prueba `run.sh`, `deploy.sh` y la promoción, no solo el arranque del stack. Permisos mínimos (`permissions: {}` y solo lectura por job), acciones fijadas por SHA, ningún
secreto. `scripts/check-workflow-runners.sh` falla si un workflow intenta usar un runner que no sea de GitHub o un
workflow reutilizable de otro repositorio.

### 2. Despliegue local con `run.sh`

| Comando | Qué hace |
|---|---|
| `./run.sh up` / `down` | Entorno de desarrollo (`b2b-orders-dev`) y su *smoke test* |
| `./run.sh test` | Pruebas de los tres servicios dentro de contenedores |
| `./run.sh staging` | Construye las imágenes `b2b-orders/<servicio>:<versión>` desde `git archive HEAD`, despliega `b2b-orders-staging` y ejecuta el *smoke test*. No marca nada: la marca la escribe QA |
| `./run.sh production [ref]` | Despliega en `b2b-orders-production` las etiquetas `staging-verified-<versión>` del código de `ref` (por defecto `HEAD`). No construye |

- **Versión = árbol de código de git** (`HEAD^{tree}` abreviado a 12 caracteres), no el commit. El merge de
  `release` en `main` crea un commit nuevo con el mismo árbol, así que production en `main` encuentra lo que pasó
  staging en `release`; si el código difiere, se niega. Mismo principio que `verified-tree` en ADR-004.
- `staging` exige un árbol de trabajo limpio y construye desde `git archive HEAD`: los archivos ignorados nunca
  entran en una imagen. `./run.sh e2e staging` (QA) deriva la versión de las imágenes en marcha (las cuatro, misma versión), exige que sea la de `HEAD`, construye la imagen QA desde `git archive HEAD`, borra la marca previa de esa versión y solo etiqueta `staging-verified-<versión>` si la suite pasa; `e2e dev` nunca marca.
- `production` despliega la propia etiqueta `staging-verified-<versión>`, no `:<versión>`: esa etiqueta solo la escribe QA tras una
  suite correcta en staging, mientras que `:<versión>` cambia en cada build.
- `scripts/deploy.sh` mantiene el *rollback* de los cuatro servicios (fallo de salud, *smoke test* o Ctrl+C) y la
  negativa a desplegar con el proyecto antiguo `b2b-orders` activo. Acepta etiquetas locales por versión
  (con o sin `staging-verified-`) o imágenes fijadas por *digest*; nunca `latest`.
- Portable: bash 3.2 (macOS), Linux y Git Bash en Windows; `shellcheck` en CI.

### 3. Ramas

`feature/* → release → main`, con PR. Sin ramas protegidas mientras el repositorio sea privado en el plan Free; al
hacerlo público se protegen `release` y `main` con el check `ci` obligatorio (ver README, *Al hacer público el
repositorio*).

## Consecuencias

**Positivas**

- Cualquiera que clone el repositorio ejecuta, prueba y despliega con **solo Docker**, sin cuentas ni credenciales.
- Desaparece el riesgo más alto del modelo de amenazas (T-34) y los controles del runner y del registro
  (RS-18a, RS-18d, RS-18e, RS-18h) dejan de aplicar.
- Menos piezas: se eliminan `deploy.yml`, `infra/ci-runner/`, la publicación en GHCR y la configuración de
  `actionlint` para etiquetas propias.

**Negativas**

- **El despliegue ya no es automático:** hay que ejecutar `./run.sh staging` tras integrar en `release`. Para un
  proyecto local de una persona es un comando; en un equipo real el despliegue lo haría un CD hacia un entorno
  compartido (ver *Condiciones para revisar*).
- **La marca `staging-verified` es local:** vive en el Docker de quien desplegó. No prueba nada a terceros (lo que sí
  hacía la etiqueta en GHCR), y alguien con acceso al Docker local podría crearla a mano. Se acepta: quien tiene ese
  acceso ya controla los contenedores.
- **Sin artefacto compartido:** cada máquina construye sus imágenes. Los Dockerfiles fijan versiones exactas
  de las imágenes base, así que las diferencias entre máquinas se limitan a lo que cambie en los repositorios de
  paquetes en el momento del build.

## Actualización: QA end-to-end separado del despliegue

El despliegue (`scripts/deploy.sh`) despliega y comprueba que el entorno está sano: *smoke test* no funcional
(salud, aislamiento de red, tópicos, MongoDB) y, en production, una compuerta de configuración (la simulación de
fallos debe estar apagada, T-35; si no, *rollback*). Las pruebas funcionales de las APIs viven en una suite QA
aparte (`e2e/`; `qa-e2e` no es un entorno sino un contenedor ejecutor de pruebas, bajo `profiles: ["qa"]`) que se ejecuta con `./run.sh e2e [dev|staging]` contra un
entorno ya levantado. `deploy.sh` nunca la invoca, y `run.sh` se niega a ejecutarla contra production. El CI la
ejecuta contra staging como un paso propio, tras el despliegue. **La marca `staging-verified-<versión>` que production exige la escribe QA (`./run.sh e2e staging`, solo si la suite pasa), no el despliegue.**

## Actualización 2026-12-03: entrega podada

Se eliminó lo que no aportaba a un proyecto local de una persona. Dos entornos locales se mantienen: staging
(testing) y production (entregable).

- **Sin marcas ni promoción por árbol:** `./run.sh staging` y `./run.sh production` construyen el código commiteado
  (`git archive HEAD`), despliegan con `compose up --wait` y ejecutan el *smoke test*. No existen las etiquetas
  `staging-verified-*`; `./run.sh e2e [dev|staging]` ejecuta la suite QA sin marcar nada.
- **Sin *rollback* automático:** si el despliegue falla, se corrige y se vuelve a desplegar; los datos nunca se
  revertían.
- **Sin compuerta de simulación de fallos ni pruebas de scripts de despliegue:** production exporta
  `FAULT_INJECTION_ENABLED=false` (gana sobre `.env`).
- **Sin `check-workflow-runners.sh`:** `zizmor` y `actionlint` cubren los workflows.
- Las imágenes llevan la etiqueta del árbol de git y `:<PLATFORM_VERSION>` (ver CHANGELOG.md).
- El job `deployment-test` del CI queda en: staging, *smoke test*, QA e2e y limpieza.
- La red `data` es `internal`.

Donde esta página describe marcas, `staging-verified`, *rollback* o la negativa a promover, ha quedado superada por
esta actualización.

## Condiciones para revisar esta decisión

- Aparece un entorno compartido (nube, Kubernetes) o más de una persona necesita desplegar al mismo entorno:
  volver a un CD con registro de imágenes, firma o atestación y *environments* con aprobación.
- El repositorio pasa a una organización con plan Team/Enterprise: aprovechar *environments* y *rulesets*.
