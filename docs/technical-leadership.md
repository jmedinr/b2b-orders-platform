# Plan de liderazgo técnico — equipo de 4 personas

Objetivo: que el equipo avance **en paralelo** sin perder coherencia. Cada servicio tiene un dueño de extremo a
extremo; el Tech Lead es dueño de lo que cruza los límites (contratos, integración, estándares) y no se convierte
en cuello de botella del código de nadie.

## 1. División inicial del trabajo y ownership

| Persona | Dueño de extremo a extremo | También |
|---|---|---|
| **Tech Lead** | Contratos (`contracts/`), Docker Compose, CI, pruebas de integración de plataforma, ADRs | *Pairing* con Dev Java en idempotencia y consistencia (el área de mayor riesgo); revisión obligatoria de cambios a contratos, reglas financieras y concurrencia |
| **Dev Java** | `order-processor` completo: dominio, casos de uso, adaptadores, pruebas | Define con el TL los stubs del consumidor a partir de los contratos |
| **Dev Go** | `products-api` completo: dominio, HTTP, datos semilla, pruebas, Dockerfile | Valida sus errores contra el estándar `common/problem.yaml` en tests |
| **Dev TypeScript** | `clients-api` completo: módulo, validación, errores, datos semilla, pruebas, Dockerfile | Valida sus respuestas contra su OpenAPI en tests |

**Por qué vertical y no por capas.** Partir `order-processor` en "dominio para el TL, adaptadores para un dev"
fragmenta la responsabilidad: nadie responde por el comportamiento completo y cada integración entre capas se
vuelve una negociación. Con dueño único por servicio, el TL aporta donde más riesgo hay (consistencia) en modo
*pairing*, sin quitarle la propiedad a nadie.

## 2. Dependencias y orden de integración

```
Día 1, primeras horas ── contratos congelados (v1) + docker-compose con Kafka y MongoDB
        │
        ├── products-api   (independiente)
        ├── clients-api    (independiente)
        └── order-processor dominio  ─→  adaptadores con WireMock (stubs desde los contratos)
                                                    │
Integración temprana ──────────────────────────────┴── order-processor contra las APIs reales en Compose
```

- Lo único bloqueante es el **contrato**, no la implementación. Nadie espera a que otro termine.
- La primera integración real ocurre en cuanto existe un *happy path* de punta a punta, no al final.

## 3. Contratos acordados antes de programar

Todos en [`contracts/`](../contracts/README.md):

- Esquemas de `orders.created.v1` y `orders.processed.v1`, y headers y categorías de `orders.processing.dlt`.
- OpenAPI de Products API y Clients API, incluyendo los **códigos de error** (no solo el happy path).
- Contrato de error RFC 9457 y su clasificación: qué es reintentable, qué es definitivo y qué es rechazo de negocio.
- Propagación de `X-Correlation-Id` / `X-Order-Id` y campos mínimos de log.
- Identificadores semilla compartidos: los mismos `clientId` y `productId` en las APIs y en los eventos de prueba,
  incluidos los IDs de simulación de fallos.

## 4. Branches, pull requests y code review

- **Ramas cortas con una rama de *release*:** las ramas de trabajo (`feat/…`, `fix/…`, `docs/…`, `ci/…`) viven
  menos de 2 días y se integran con PR en **`release`**. `release` es el ambiente de testing: cada integración se
  prueba y se despliega en staging. Cuando staging está validado, un PR `release` → **`main`** promueve el
  entregable a production con `./run.sh production`, con las mismas imágenes y sin reconstruir
  ([ADR-005](adr/005-simplified-local-delivery.md)).
  production se niega a desplegar imágenes de un commit que no pasó staging.
- **PR pequeño:** un objetivo, idealmente < 400 líneas efectivas. Plantilla: qué cambia, por qué, cómo se probó, si
  toca un contrato.
- **Review:** 1 aprobación. Aprobación **del propietario** del contrato si se toca `contracts/` (vía `CODEOWNERS`).
  Aprobación del TL si se tocan reglas financieras, idempotencia o concurrencia.
- **Foco de la revisión:** riesgo y evidencia (manejo de errores, casos límite, pruebas, aislamiento del dominio),
  no estilo: el estilo lo resuelven los linters. Cada comentario dice si es **bloqueante** o **sugerencia**.

## 5. Controles mínimos de CI (en cada PR)

| Control | Java | Go | TypeScript | Contratos |
|---|---|---|---|---|
| Compila / tipos | `mvn verify` | `go build ./...`, `go vet` | `tsc --noEmit` (strict) | — |
| Lint / formato | Spotless | `gofmt`, `golangci-lint` | ESLint, Prettier | Redocly lint, ajv |
| Pruebas | Unitarias + Testcontainers | `go test -race` | Jest + Supertest | Ejemplos validan |
| Compatibilidad | — | — | — | `oasdiff breaking --fail-on ERR` contra `main` + caso canario que debe fallar |
| Deriva de contrato | — | OpenAPI regenerada = commiteada | OpenAPI regenerada = commiteada | `git diff --exit-code contracts/openapi/` |
| SCA (dependencias) | `dependency-check` (transitivas) | `govulncheck` | `npm audit --omit=dev` | — |
| Seguridad transversal | `gitleaks` (secretos), `osv-scanner`, SAST (Semgrep o CodeQL), `trivy image`, `hadolint` y política de contenedores (`jq` sobre `docker compose config`), `actionlint` + `zizmor` sobre los workflows | | | Invariantes de seguridad de los esquemas |

Los controles de seguridad siguen el [modelo de amenazas](requirements-and-threat-model.md) (RS-05, RS-09, RS-11,
RS-17, RS-18b, RS-18c, RS-18f, RS-18g, RS-18i). Fallan con hallazgos de severidad Crítica o Alta que tengan corrección disponible. Las excepciones
se registran con fecha de revisión.

Un pipeline por servicio, disparado por cambios en su carpeta (o en `contracts/`), para que el CI sea rápido. Build,
pruebas y escaneos corren en runners alojados por GitHub, sin secretos; el despliegue es local con `run.sh`.

## 6. Criterios para aprobar o rechazar una decisión técnica

**Se aprueba** si:

- resuelve un problema real del alcance actual, con evidencia (un fallo, una medición, un requisito);
- respeta los límites: el dominio no depende de infraestructura y ningún servicio conoce las tripas de otro;
- define qué pasa cuando falla y bajo concurrencia;
- viene con pruebas que demuestran el comportamiento;
- es reversible, o su irreversibilidad está justificada en un ADR.

**Se rechaza** si:

- añade una pieza (librería, base de datos, patrón) sin un problema medido que la justifique;
- rompe un contrato sin versionarlo;
- confía la corrección a operaciones no atómicas o a "en la práctica no pasa";
- nadie del equipo, además del autor, podría mantenerla.

## 7. Plan de entrega incremental y rollback

| Incremento | Contenido | Criterio de salida |
|---|---|---|
| 1. Slice vertical | Happy path de punta a punta: evento → APIs → cálculo → MongoDB → `orders.processed.v1` | E2E automatizado en verde |
| 2. Reglas completas | Elegibilidad, rechazos con razón, impuestos por mercado y régimen, descuento | Matriz unitaria completa |
| 3. Resiliencia | Idempotencia, versiones, reintentos, DLT, reanudación de publicación | E2E de fallos y concurrencia en verde |
| 4. Operabilidad | Logs correlacionados, métricas, alertas, runbook | Diagnóstico de un pedido "perdido" ensayado |

**Rollout:** imagen inmutable, identificada por *digest* y etiquetada por commit y por árbol de código.
- Primero va a **staging** (rama `release`), donde se prueba.
- Después, la misma imagen se promueve a **production** (rama `main`).
- El grupo de consumidores de Kafka rebalancea solo al reemplazar `order-processor`.

**Rollback automático:** si los *healthchecks* o el *smoke test* fallan, `scripts/deploy.sh` vuelve a las imágenes
anteriores y el pipeline termina en error (verificado con una imagen rota en staging).

**Rollback manual:** volver a la imagen anterior. Es seguro porque (a) el documento lleva `schemaVersion` y la versión
anterior debe saber leer documentos de la nueva (cambios de esquema siempre aditivos primero) y (b) los offsets no
confirmados se reprocesan de forma idempotente. Si el fallo produjo `TECHNICAL_FAILURE` o mensajes en la DLT, se
hace *replay* tras el rollback: el diseño permite reprocesar el mismo evento.

**Cambios de contrato:** nunca en el mismo despliegue que el código que los consume; primero *expand*, luego el
código y al final *contract*.

## 8. Principales riesgos técnicos y responsables

| Riesgo | Mitigación | Responsable |
|---|---|---|
| Duplicados o versiones desordenadas causan doble efecto o sobrescritura | `_id = orderId` + escritura condicional; prueba de concurrencia real | Dev Java + TL (*pairing*) |
| Pedido persistido sin evento, o pérdida de mensajes | Outbox embebido + commit al final + error handler sin salto | Dev Java + TL |
| Errores de redondeo o de tasas | `BigDecimal` de extremo a extremo; matriz unitaria; golden test | Dev Java |
| Degradación de una API arrastra al worker | Timeouts, reintentos acotados, presupuesto por pedido, concurrencia limitada | Dev Java (consumo) + Dev Go / Dev TS (rendimiento y códigos correctos) |
| Divergencia de contratos entre equipos | Contratos versionados, `CODEOWNERS`, validación en CI de ambos lados | TL |
| Partición bloqueada sin que nadie lo note | Alerta de *lag* y de reintentos de infraestructura | TL |

## 9. Desacuerdo técnico entre dos integrantes

1. **Separar posición de problema:** cada uno escribe en pocas líneas qué problema resuelve su opción y qué riesgo ve
   en la otra.
2. **Criterios explícitos y acordados antes de comparar:** corrección bajo fallo, complejidad operativa, facilidad de
   prueba, reversibilidad, coste de mantenimiento.
3. **Evidencia sobre opinión:** si sigue empatado, una prueba de concepto con tiempo acotado (≤ 2 h) que mida lo que
   está en disputa.
4. **Decidir y comprometerse:** si no hay consenso, decide el dueño del componente; si cruza límites, decide el TL.
   Se registra en un ADR breve con la alternativa descartada y la **condición de revisión**, para que la persona que
   no ganó sepa qué evidencia reabriría la decisión.
5. Lo que no se negocia: correctitud, seguridad y contratos.

## 10. Definición de terminado para la primera versión productiva

- Reglas de elegibilidad, descuento e impuestos implementadas y cubiertas por pruebas unitarias deterministas.
- Los tres casos de concurrencia (mismo `eventId`, misma versión con otro `eventId`, versión obsoleta) demostrados
  con pruebas automatizadas contra MongoDB real.
- Fallos transitorios, definitivos, de persistencia y de publicación probados, con su destino correcto (estado, DLT
  o bloqueo).
- Logs JSON correlacionados por `orderId` y `eventId`; métricas de éxito, rechazo, reintento, DLT, duplicados y
  latencia; alerta de *lag*.
- Healthchecks en los tres servicios; apagado controlado.
- `docker compose up` levanta todo; el README explica cómo publicar un evento y verificar el resultado.
- CI en verde: build, lint, pruebas, contratos, secretos y dependencias.
- Documentación al día: propuesta, ADRs, notas de implementación con deuda y riesgos residuales.
- Ningún secreto en el repositorio ni en los logs.
- Matriz de [requisitos y amenazas](requirements-and-threat-model.md) (§9): ninguna fila de alcance obligatorio en
  🟡. Esto incluye `RF`, `RNF`, `RS`, `CA`, `T` y entregables `E`, y un estado mixto cuenta como 🟡. Las ⚪ solo
  valen con motivo y responsable.
- Cada PR pasó por revisión de código **y** de seguridad; las amenazas nuevas se añadieron a la matriz.

**Para una versión productiva**, además: ninguna fila de alcance **Prod.** puede quedar en ⚪ por ser "solo local".
Eso exige autenticación y TLS entre componentes, ACL de Kafka y gestión de secretos (RS-15).
