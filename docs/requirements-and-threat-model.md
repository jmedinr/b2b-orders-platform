# Requisitos, casos de uso y modelo de amenazas

Documento de diseño que traduce el enunciado y la [propuesta de arquitectura](architecture-proposal.md) en
requisitos **verificables**. Cada requisito, caso de abuso y amenaza tiene un identificador estable y apunta a la
prueba que lo demuestra. Así se sabe qué probar en cada fase y qué falta.

- **Convención de identificadores:** `RF` funcional · `RNF` no funcional · `CU` caso de uso · `CA` caso de abuso ·
  `RS` requisito de seguridad · `T` amenaza (STRIDE).
- **Estado:** ✅ implementado y probado · 🟡 planificado (fase indicada) · ⚪ aceptado o fuera de alcance (con motivo).
- **Mantenimiento:** cada PR que implemente o cambie un requisito actualiza su fila (estado y prueba). La revisión de
  seguridad de cada PR contrasta el cambio con la matriz de amenazas (§7).

---

## 1. Alcance, actores y activos

| Actor | Tipo | Interacción |
|---|---|---|
| Productor de pedidos | Sistema externo (fuera de alcance) | Publica en `orders.created.v1` |
| `order-processor` | Servicio propio | Consume, enriquece, decide, persiste, publica |
| `products-api`, `clients-api` | Servicios propios | Responden consultas de `order-processor` |
| Consumidores aguas abajo | Sistemas externos | Leen `orders.processed.v1` |
| Operador / soporte | Persona | Diagnostica, hace *replay* desde la DLT, despliega |
| Desarrollador / CI | Persona / sistema | Cambia código y contratos, construye y despliega imágenes |

| Activo | Por qué importa |
|---|---|
| Resultado del pedido (estado, importes) | Efecto de negocio y contable; debe ser único y correcto |
| Datos del cliente (segmento, régimen fiscal) | Determinan descuentos e impuestos; información comercial |
| Catálogo (estado, categoría fiscal) | Determina elegibilidad e impuestos |
| Eventos en Kafka (entrada, salida, DLT) | Fuente y salida del proceso; la DLT conserva *payloads* originales |
| Contratos (OpenAPI, JSON Schema) | Romperlos rompe la integración entre equipos |
| Imágenes y pipeline de despliegue | Lo que se despliega es lo que corre: cadena de suministro |

---

## 2. Requisitos funcionales

| ID | Requisito | Origen | Fase | Prueba que lo demuestra | Estado |
|---|---|---|---|---|---|
| RF-01 | Consumir `orders.created.v1` con clave `orderId` | PDF §3, §5 | 3 | E2E Testcontainers: evento publicado → resultado persistido | 🟡 |
| RF-02 | Validar el contrato de entrada: obligatorios, `items` 1–100, `productId` único, `quantity` entero > 0, `unitPrice` ≥ 0, mercado MX/CO/PE, moneda acorde, `eventVersion` ≥ 1, clave = `orderId` si no es nula, identificadores con patrón | PDF §5; propuesta S2, S5, S18, S19 | 2 | Unitarias del validador (un caso por regla y límite) | 🟡 |
| RF-03 | Un mensaje inválido no se persiste como pedido y va a la DLT `VALIDATION_ERROR` | PDF §5, §11 | 3 | E2E: inválido → DLT, sin documento en MongoDB | 🟡 |
| RF-04 | Consultar el cliente en `clients-api` | PDF §3 | 3 | Adaptador HTTP con WireMock | 🟡 |
| RF-05 | Consultar cada producto en `products-api` por mercado | PDF §3 | 3 | Adaptador HTTP con WireMock | 🟡 |
| RF-06 | Elegibilidad: cliente existe y `ACTIVE`, mismo mercado, productos existen y `ACTIVE`; si no, `REJECTED` con razón y precedencia determinista | PDF §7; propuesta S17 | 2 | Unitarias de `EligibilityPolicy` (cada regla y combinaciones) | 🟡 |
| RF-07 | Descuento 3 % por línea para `WHOLESALE` con cantidad ≥ 20 | PDF §7 | 2 | Unitarias en el umbral (19, 20, 21) y por segmento | 🟡 |
| RF-08 | Impuestos por mercado × categoría; 0 % si el régimen es `EXEMPT` | PDF §7 | 2 | Unitaria parametrizada de la matriz 3 × 3 + exención | 🟡 |
| RF-09 | Cálculo por línea con `BigDecimal`, `HALF_UP` a 2 decimales; totales = suma de importes redondeados | PDF §7 | 2 | Unitarias de redondeo + *golden test* del enunciado | 🟡 |
| RF-10 | Persistir el resultado (`APPROVED`, `REJECTED`, `TECHNICAL_FAILURE`) con los campos mínimos del PDF §8 | PDF §8 | 3 | Adaptador MongoDB con Testcontainers | 🟡 |
| RF-11 | Publicar `orders.processed.v1` para `APPROVED` y `REJECTED` | PDF §9 | 3 | E2E: resultado en el tópico de salida, válido contra el esquema | 🟡 |
| RF-12 | Enviar a `orders.processing.dlt` con el mensaje original y la metadata mínima | PDF §11 | 3 | E2E: cabeceras de la DLT conforme al contrato | 🟡 |
| RF-13 | Mismo `eventId` repetido: sin segundo efecto de negocio | PDF §10 caso 1 | 3 | Concurrencia real con 2 hilos + E2E de duplicado | 🟡 |
| RF-14 | Mismo `orderId` y `eventVersion` con distinto `eventId`: el primero gana, el segundo a la DLT `VERSION_CONFLICT` | PDF §10 caso 2 | 3 | Concurrencia real + E2E | 🟡 |
| RF-15 | Versión menor tras una mayor: se descarta sin sobrescribir | PDF §10 caso 3 | 3 | E2E v2 → v1 + inserción simultánea v1/v2 | 🟡 |
| RF-16 | `products-api`: `GET /products/{productId}?market=`, validación, errores RFC 9457, ≥ 10 productos semilla en 3 mercados | PDF §6 | 1 | Unitarias Go + prueba del handler | 🟡 |
| RF-17 | `clients-api`: `GET /clients/{clientId}`, validación explícita, errores RFC 9457, ≥ 6 clientes semilla en 3 mercados | PDF §6 | 1 | Unitarias Jest + prueba del endpoint con Supertest | 🟡 |
| RF-18 | `GET /health` (*liveness*) en los tres servicios | PDF §6 | 0.5 | `router_test.go`, `health.e2e-spec.ts`, `HealthEndpointTest` + *smoke test* | ✅ |
| RF-19 | Simulación de fallos transitorios y definitivos activable por configuración | PDF §15 | 1 | Pruebas de cada ID de fallo con el flag activado y desactivado | 🟡 |
| RF-20 | (Opcional) `GET /orders/{orderId}` y app Flutter | PDF §18 | 5 | — | ⚪ opcional |

---

## 3. Requisitos no funcionales

| ID | Atributo | Requisito medible | Fase | Prueba / evidencia | Estado |
|---|---|---|---|---|---|
| RNF-01 | Consistencia | Nunca un evento publicado sin pedido persistido; un pedido persistido sin evento solo de forma transitoria; un solo efecto de negocio por pedido | 3 | E2E de reanudación `PENDING`, escritura condicional, `PUBLISHED` condicional | 🟡 |
| RNF-02 | Resiliencia | Timeouts HTTP 500 ms / 1.5 s; 3 intentos con *backoff* y *jitter*; presupuesto de 10 s por pedido; fallos transitorios de infraestructura bloquean la partición sin perder mensajes | 3–4 | WireMock con retrasos y 5xx; E2E con MongoDB detenido | 🟡 |
| RNF-03 | Rendimiento | Peor caso por registro ≈ 65 s × `max.poll.records=3` < `max.poll.interval.ms` (300 s); latencia de un pedido ≈ la de su llamada HTTP más lenta | 3 | Revisión de configuración; prueba de carga opcional | 🟡 |
| RNF-04 | Escalabilidad | Paralelismo entre pedidos por particiones (3); dentro de un pedido, máx. 8 llamadas simultáneas | 3 | Prueba con pedido de 100 ítems: nunca más de 8 en vuelo | 🟡 |
| RNF-05 | Precisión | Ningún importe pasa por `double`: `BigDecimal` en Jackson y `Decimal128` en MongoDB | 2–3 | Test de deserialización + test del tipo BSON persistido | 🟡 |
| RNF-06 | Observabilidad | Logs JSON con esquema común (`timestamp`, `level`, `service`, `message`, `correlationId`); una línea por transición; métricas del Anexo B de la propuesta | 0.5–4 | Tests de formato de log (✅ en los 3 esqueletos); métricas en fase 4 | 🟡 parcial |
| RNF-07 | Mantenibilidad | El dominio no depende de Spring, Kafka, MongoDB ni HTTP | 2 | Regla ArchUnit | 🟡 |
| RNF-08 | Compatibilidad | Contratos sin cambios incompatibles no versionados; OpenAPI generada = commiteada | 1, CI | `oasdiff --fail-on ERR` + canarios; *drift check* | 🟡 |
| RNF-09 | Operabilidad | Despliegue de un comando; apagado controlado con drenaje acotado (salida 0); *smoke test* de despliegue | 0.5 | `docker compose up --wait`, `scripts/smoke-test.sh`, código de salida al detener | ✅ |
| RNF-10 | Portabilidad | Todo corre en contenedores; el build funciona en Linux, macOS y Windows | 0.5, CI | CI en runner Linux | 🟡 |
| RNF-11 | Calidad | Tests, lint y typecheck en verde en cada PR; revisión de código y de seguridad antes de integrar | CI | Pipeline obligatorio | 🟡 |

---

## 4. Casos de uso

| ID | Actor | Flujo principal | Postcondición | Requisitos | Prueba |
|---|---|---|---|---|---|
| CU-01 Procesar pedido elegible | Productor → `order-processor` | Evento válido → consulta cliente y productos → elegible → calcula → persiste `PENDING` → publica → `PUBLISHED` → commit | `APPROVED` persistido y publicado una vez | RF-01, 04–11 | E2E *happy path* |
| CU-02 Rechazar pedido no elegible | Productor → `order-processor` | Cliente bloqueado, de otro mercado, o producto inexistente o descontinuado | `REJECTED` con `reason` determinista, publicado, `totals = null` | RF-06, 10, 11 | E2E de rechazo por cada regla |
| CU-03 Desviar mensaje inválido | Productor → `order-processor` | JSON roto o regla de contrato incumplida | Mensaje original en la DLT `VALIDATION_ERROR`; nada persistido | RF-02, 03, 12 | E2E |
| CU-04 Reentrega del mismo evento | Kafka (*at-least-once*) | El mismo `eventId` llega otra vez (o dos veces a la vez) | Sin segundo efecto; si estaba `PENDING`, se republica el mismo evento de salida | RF-13 | Concurrencia + E2E |
| CU-05 Revisión del pedido | Productor | Llega `eventVersion` mayor | El documento se reemplaza; nuevo evento de salida | RF-15, 10, 11 | E2E v1 → v2 |
| CU-06 Dependencia caída | `order-processor` | `clients-api` o `products-api` responden 5xx/429 o no responden | Tras 3 intentos: `TECHNICAL_FAILURE` + DLT; nunca aprobación parcial | RF-12, RNF-02 | WireMock + fallos simulados en Compose |
| CU-07 *Replay* desde la DLT | Operador | Reenvía un mensaje de la DLT tras resolver la causa | El mismo evento puede sobrescribir su `TECHNICAL_FAILURE` y terminar en `APPROVED`/`REJECTED` | RF-13, RNF-01 | E2E TF → *replay* → `APPROVED` |
| CU-08 Consultar producto | `order-processor` → `products-api` | `GET /products/{id}?market=` | 200, 404 con `code` de negocio, 400 o 5xx según el contrato | RF-16 | Handler test |
| CU-09 Consultar cliente | `order-processor` → `clients-api` | `GET /clients/{id}` | 200, 404 `CLIENT_NOT_FOUND`, 400 o 5xx según el contrato | RF-17 | Supertest |
| CU-10 Diagnosticar pedido "perdido" | Operador | Runbook del Anexo B: Kafka → lag → DLT → MongoDB → logs | Causa identificada con evidencia | RNF-06 | Ensayo del runbook (fase 4) |
| CU-11 Desplegar y revertir | Desarrollador / CI | Push a `main` → CI → despliegue → *smoke test*; si falla, vuelve a la versión anterior | Versión sana desplegada | RNF-09, 11 | Pipeline de CD (siguiente fase) |

---

## 5. Casos de abuso

Cada caso describe a un actor malicioso o descuidado, lo que intenta y la defensa que lo neutraliza.

| ID | Abusador | Intención / técnica | Defensa (RS) | Prueba | Estado |
|---|---|---|---|---|---|
| CA-01 | Productor comprometido o con un bug | Enviar precios manipulados (`unitPrice` 0 o mínimo) para obtener mercancía casi gratis | **El precio viene del evento y ninguna API lo valida**: riesgo aceptado del diseño del enunciado. Se registra el precio recibido, con trazabilidad (RS-13). En producción: autenticación y ACL del productor (RS-15) y conciliación contra una lista de precios | — | ⚪ riesgo aceptado |
| CA-02 | Productor | Cantidades o precios desmesurados (`quantity` 2³¹, `unitPrice` 1e400) para desbordar cálculos | Límites de tamaño numérico y de longitud (RS-03); `BigDecimal` sin `double` (RNF-05) | Unitarias del validador con valores extremos | 🟡 F2 |
| CA-03 | Productor o atacante en la red | Reenviar un evento antiguo (versión menor) para revertir un pedido | Guarda de versión atómica (RS-12) | E2E v2 → v1 | 🟡 F3 |
| CA-04 | Productor | Publicar otro evento con la misma versión para sobrescribir un resultado | `VERSION_CONFLICT`: el primero gana y el conflicto queda visible en la DLT | Concurrencia + E2E | 🟡 F3 |
| CA-05 | Productor | Inyección NoSQL mediante identificadores (`{"$gt": ""}`, `$where`) | Patrón de identificadores (RS-01) y consultas tipadas con valores, nunca operadores desde la entrada (RS-02) | Unitarias con IDs maliciosos; test del adaptador | 🟡 F2–3 |
| CA-06 | Productor | *Path traversal* o SSRF a través del `productId` en la URL (`../admin`, `%2F`, `http://...`) | Patrón de identificadores (RS-01) y construcción de URL con plantilla y codificación (RS-02) | Test del adaptador HTTP con IDs maliciosos | 🟡 F2–3 |
| CA-07 | Productor | Mensaje gigante o JSON con anidamiento profundo (*JSON bomb*) para agotar memoria | Límite de tamaño de mensaje; límites de Jackson (profundidad, longitud de números y cadenas); máx. 100 ítems (RS-03) | Unitarias del parser con *payloads* límite | 🟡 F2 |
| CA-08 | Contenedor comprometido en la red | Leer o alterar MongoDB o Kafka directamente | Redes segmentadas (RS-10); en producción, autenticación y ACL (RS-15) | Prueba de aislamiento de red | ✅ (aislamiento) / ⚪ (auth local) |
| CA-09 | Cliente interno curioso o comprometido | Enumerar clientes y productos por fuerza bruta | Sin datos sensibles en las respuestas (RS-16); en producción, autenticación de servicio y *rate limiting* | — | ⚪ local |
| CA-10 | Productor | Inyección en logs (CRLF, secuencias de escape en IDs) para falsear líneas | Logs JSON que escapan los valores (RS-06); patrón de identificadores (RS-01) | Test de log con valores maliciosos | 🟡 F2 |
| CA-11 | Atacante con acceso a la DLT | Publicar un mensaje falso en la DLT para que un operador lo "reprocese" | El *replay* vuelve a pasar por toda la validación (RS-01); en producción, ACL de escritura en la DLT (RS-15) | E2E de *replay* con mensaje inválido | 🟡 F3 |
| CA-12 | Cliente de las APIs | `X-Correlation-Id` enorme o con caracteres de control | Longitud máxima de 128 y juego de caracteres validado; si no cumple, se reemplaza (RS-01, RS-06) | Unitarias del middleware de correlación | 🟡 F1 |
| CA-13 | Dependencia lenta (maliciosa o degradada) | Retener los hilos del worker con respuestas muy lentas | Timeouts y presupuesto por pedido (RS-04); semáforo por pedido | WireMock con retrasos | 🟡 F3 |
| CA-14 | Atacante de cadena de suministro | Imagen base, dependencia o distribución de Maven alterada | Versiones fijadas, checksums estrictos, escaneo de CVE (RS-11) | CI | ✅ parcial / 🟡 CI |
| CA-15 | Desarrollador descuidado | Commitear un secreto o meter un `.env` en una imagen | gitleaks en CI y *hook*; `.dockerignore` (RS-05) | CI | ✅ parcial / 🟡 CI |
| CA-16 | Atacante con acceso al runner de CI/CD | Usar el acceso al socket de Docker del runner para controlar el host | Repo privado, sin PRs de forks en el runner propio, runner efímero y dedicado (RS-18) | Configuración del pipeline | 🟡 CI/CD |

---

## 6. Requisitos de seguridad

Basados en OWASP ASVS 5.0 y OWASP API Security Top 10 (2023).

| ID | Requisito | Referencia | Dónde se aplica | Verificación | Estado |
|---|---|---|---|---|---|
| RS-01 | **Validación estricta de entrada** en eventos y APIs: esquema, tipos, rangos, patrón `^[A-Za-z0-9_-]{1,64}$` para identificadores y lista cerrada de valores | ASVS V2 · API3 | Validador de `order-processor`; Huma; `ValidationPipe` | Unitarias por regla | 🟡 F1–2 |
| RS-02 | **Sin intérpretes alimentados por la entrada**: consultas de MongoDB con valores tipados (nunca operadores u objetos desde el evento); URLs construidas con plantilla y codificación | ASVS V1 · CWE-943 · CWE-918 | Adaptadores MongoDB y HTTP | Tests de adaptador con entradas maliciosas | 🟡 F3 |
| RS-03 | **Límites de tamaño**: mensaje Kafka ≤ 1 MiB; ≤ 100 ítems; números ≤ 30 caracteres y escala ≤ 4 en `unitPrice` (propuesta a acordar con el dueño del contrato); anidamiento JSON ≤ 20; cabeceras HTTP ≤ 16 KiB | ASVS V2 · API4 | Parser de eventos; servidores HTTP | Unitarias con *payloads* límite | 🟡 F1–2 (cabeceras ✅) |
| RS-04 | **Timeouts en todo I/O**: HTTP cliente y servidor, MongoDB, productor de Kafka, sondas | ASVS V13 · API4 | Los tres servicios | Configuración + WireMock | ✅ servidores / 🟡 clientes |
| RS-05 | **Sin secretos en el repositorio ni en las imágenes** | ASVS V13 · CWE-798 | Repo, `.dockerignore`, CI | gitleaks en CI | ✅ `.dockerignore` / 🟡 CI |
| RS-06 | **Logs seguros**: JSON escapado, sin PII ni secretos, sin *payloads* completos; `correlationId` validado | ASVS V16 · CWE-117 · CWE-532 | Los tres servicios | Tests de formato de log | ✅ formato / 🟡 correlación |
| RS-07 | **Errores genéricos**: RFC 9457 sin *stack trace* ni detalles internos; nada de esto en la DLT | ASVS V16 · API8 | APIs; publicador de DLT | Tests de handler y de cabeceras DLT | 🟡 F1, F3 |
| RS-08 | **Cabeceras de seguridad HTTP** y nada que identifique el framework | ASVS V3 · API8 | APIs | e2e de cabeceras | ✅ `clients-api` / 🟡 `products-api` (F1) |
| RS-09 | **Mínimo privilegio en contenedores**: no root, solo lectura, sin *capabilities*, `no-new-privileges`, límites de CPU/memoria/procesos | CIS Docker · CWE-250 | `docker-compose.yml`, Dockerfiles | `docker inspect` en la revisión de seguridad | ✅ |
| RS-10 | **Segmentación de red**: solo `order-processor` alcanza Kafka y MongoDB | Defensa en profundidad | `docker-compose.yml` | Prueba de aislamiento | ✅ |
| RS-11 | **Cadena de suministro**: versiones exactas (y *digests*), lockfiles, checksums estrictos, escaneo de CVE (`osv-scanner`, `govulncheck`, `npm audit`, `dependency-check`) y de imágenes (`trivy`) | ASVS V15 · OWASP A08 | Dockerfiles, CI | CI | ✅ parcial / 🟡 CI |
| RS-12 | **Integridad de datos**: escrituras condicionales atómicas, guarda de versión, `writeConcern: majority` | ASVS V15 · CWE-362 | Adaptador MongoDB | Concurrencia real | 🟡 F3 |
| RS-13 | **Trazabilidad**: `eventId`, `orderId`, `correlationId` y transiciones en logs; ubicación original y causa en la DLT | ASVS V16 | `order-processor` | E2E de cabeceras DLT y logs | 🟡 F3–4 |
| RS-14 | **Disponibilidad**: semáforo por pedido, presupuesto de tiempo, partición bloqueada con alerta en vez de pérdida | API4 | `order-processor` | WireMock y E2E | 🟡 F3–4 |
| RS-15 | **Autenticación entre componentes** (producción): SASL_SSL o mTLS con ACL por tópico en Kafka; usuarios de mínimo privilegio con TLS en MongoDB; identidad de servicio entre APIs | ASVS V4, V9 · API2 | Infraestructura de producción | — | ⚪ fuera del alcance local (documentado) |
| RS-16 | **Minimización de datos**: los contratos no exponen datos fiscales identificables, contactos ni costos; se persiste un *snapshot* mínimo del cliente, sin nombre | ASVS V14 · API3 | Contratos, documento persistido | Revisión de contratos | ✅ contratos / 🟡 F3 |
| RS-17 | **Controles de seguridad en CI**: SAST de dependencias, gitleaks y, cuando existan endpoints de negocio, DAST con OWASP ZAP | OWASP SAMM | CI | Pipeline | 🟡 CI |
| RS-18 | **Runner de CD seguro**: repo privado, sin ejecución de PRs de forks en el runner propio, runner dedicado y efímero, *token* de registro de vida corta y nunca commiteado | GitHub *hardening guide* | CI/CD | Configuración del repo y del runner | 🟡 CI/CD |

---

## 7. Modelo de amenazas (STRIDE)

### 7.1 Diagrama de flujo de datos y límites de confianza

```mermaid
flowchart LR
    subgraph EXT[Fuera de confianza]
        P[Productor de pedidos]
        D[Consumidores aguas abajo]
    end
    subgraph DATA[Red data]
        K1[(orders.created.v1)]
        K2[(orders.processed.v1)]
        K3[(orders.processing.dlt)]
        M[(MongoDB orders)]
    end
    subgraph APPS[Red apps]
        PA[products-api]
        CA[clients-api]
    end
    OP[order-processor]
    OPS[Operador]
    CI[CI/CD runner]

    P -- TB1 --> K1 --> OP
    OP -- TB2 --> PA
    OP -- TB2 --> CA
    OP --> M
    OP --> K2 -- TB3 --> D
    OP --> K3
    OPS -- TB4 --> K3
    CI -- TB5: socket Docker --> OP
```

| Límite | Qué cruza | Riesgo principal |
|---|---|---|
| TB1 Productor → Kafka | Eventos de pedido | Entrada no confiable: manipulación, inyección, desbordamiento |
| TB2 `order-processor` → APIs | Consultas HTTP | Fallos y latencia de la dependencia; SSRF a través del identificador |
| TB3 Kafka → consumidores | Resultados | Duplicados (*at-least-once*); exposición de datos |
| TB4 Operador → DLT / *replay* | Reprocesamientos | Mensajes falsos o reprocesados sin validar |
| TB5 CI/CD → Docker | Imágenes y despliegue | Control total del host a través del socket |

### 7.2 Matriz de amenazas

Riesgo = probabilidad × impacto (B, M, A). El riesgo se evalúa **con** las mitigaciones planificadas.

| ID | Elemento | STRIDE | Amenaza | Prob. | Impacto | Riesgo | Mitigación | Verificación | Estado |
|---|---|---|---|---|---|---|---|---|---|
| T-01 | `orders.created.v1` | **S**poofing | Un productor no autorizado publica pedidos | M | A | **A** local / M prod | RS-15 (ACL de escritura por tópico en producción); en local, límite de confianza documentado | — | ⚪ local |
| T-02 | Evento de entrada | **T**ampering | Precios o cantidades manipulados (CA-01, CA-02) | M | A | **A** | RS-01, RS-03; el precio del evento es un riesgo aceptado del diseño | Unitarias del validador | 🟡 F2 / ⚪ precio |
| T-03 | Evento de entrada | **T**ampering | Inyección NoSQL o *path traversal* a través de identificadores (CA-05, CA-06) | M | A | M | RS-01, RS-02 | Tests de adaptadores | 🟡 F2–3 |
| T-04 | Evento de entrada | **D**enial of service | Mensajes gigantes, *JSON bomb*, 10⁴ ítems (CA-07) | M | M | M | RS-03, RNF-04 | Unitarias con *payloads* límite | 🟡 F2 |
| T-05 | `order-processor` | **T**ampering | Reentrega, versión vieja o misma versión sobrescriben el resultado (CA-03, CA-04) | A | A | M | RS-12 (escritura condicional, guarda de versión) | Concurrencia real + E2E | 🟡 F3 |
| T-06 | `order-processor` | **R**epudiation | No poder demostrar qué evento produjo un resultado ni por qué se rechazó | M | M | B | RS-13: `eventId`, `sourceEventId`, `reason`, *snapshot*, logs por transición | E2E y logs | 🟡 F3–4 |
| T-07 | `order-processor` → APIs | **D**enial of service | Una dependencia lenta o caída retiene el worker (CA-13) | A | M | M | RS-04, RS-14: timeouts, presupuesto, semáforo, reintentos acotados | WireMock con retrasos | 🟡 F3 |
| T-08 | `order-processor` | **D**enial of service | Avalancha a la DLT durante la caída de una API | M | M | M | Alertas por tasa de DLT; propuesta de pausar el consumo (opcional) | Métricas (F4) | 🟡 F4 |
| T-09 | `products-api` / `clients-api` | **S**poofing | Un contenedor se hace pasar por una API (sin identidad de servicio) | B | A | M | RS-10 (redes); RS-15 (mTLS en producción) | Aislamiento de red | ✅ red / ⚪ mTLS |
| T-10 | APIs | **I**nformation disclosure | Errores con *stack traces*, cabeceras que revelan el framework, datos fiscales en la respuesta | M | M | B | RS-07, RS-08, RS-16 | e2e de cabeceras; tests de errores | ✅ parcial / 🟡 F1 |
| T-11 | APIs | **D**enial of service | *Slowloris*, cabeceras enormes, peticiones lentas | M | M | B | RS-03, RS-04 (timeouts de servidor, `MaxHeaderBytes`) | Configuración revisada | ✅ |
| T-12 | MongoDB | **T**ampering / **I**nfo disclosure | Acceso directo sin credenciales desde un contenedor comprometido (CA-08) | B | A | M local | RS-10 (solo `order-processor` en la red `data`); RS-15 en producción | Aislamiento de red | ✅ / ⚪ auth |
| T-13 | MongoDB | **T**ampering | Pérdida de una escritura confirmada en un *failover* (evento sin pedido) | B | A | B | RS-12: `writeConcern: majority` | Configuración + test | 🟡 F3 |
| T-14 | Kafka (salida y DLT) | **I**nformation disclosure | La DLT guarda *payloads* originales con datos comerciales | M | M | M | Retención de 14 días; ACL de lectura en producción; sin PII en cabeceras (RS-06, RS-15) | Revisión del contrato de DLT | ✅ retención / ⚪ ACL |
| T-15 | DLT / *replay* | **T**ampering | Mensaje falso inyectado en la DLT y reprocesado (CA-11) | B | A | M | El *replay* revalida todo (RS-01); ACL de escritura (RS-15) | E2E de *replay* | 🟡 F3 |
| T-16 | Logs | **T**ampering / **I**nfo disclosure | Inyección en logs (CA-10, CA-12); secretos o PII en logs | M | M | B | RS-06 | Tests de formato y de correlación | ✅ formato / 🟡 F1 |
| T-17 | Contenedores | **E**levation of privilege | Escapar o escalar desde un contenedor comprometido | B | A | B | RS-09 (no root, `cap_drop`, solo lectura, `no-new-privileges`, `/tmp` sin ejecución) | `docker inspect` en revisión | ✅ |
| T-18 | Imágenes y dependencias | **T**ampering | Imagen, paquete o distribución alterados (CA-14) | B | A | M | RS-11 | CI con escaneo | ✅ parcial / 🟡 CI |
| T-19 | Repositorio | **I**nformation disclosure | Secretos commiteados o empaquetados en imágenes (CA-15) | M | A | M | RS-05 | gitleaks en CI | ✅ parcial / 🟡 CI |
| T-20 | Runner de CI/CD | **E**levation of privilege | El socket de Docker del runner da control del host (CA-16) | B | A | M | RS-18 | Configuración del runner | 🟡 CI/CD |
| T-21 | Contratos | **T**ampering | Un cambio incompatible llega a producción y rompe a los consumidores | M | A | M | RNF-08 (`oasdiff --fail-on ERR`, *drift check*, CODEOWNERS) | CI | 🟡 CI |

### 7.3 Riesgos aceptados

| Riesgo | Motivo | Condición para revisarlo |
|---|---|---|
| Sin autenticación ni TLS entre componentes en local (T-01, T-09, T-12, T-14) | Entorno local de simulación; límite de confianza documentado y red segmentada | Cualquier despliegue fuera de la máquina local |
| El precio unitario viene del productor y no se contrasta con un catálogo de precios (T-02, CA-01) | El enunciado no define una fuente de precios; `products-api` no expone precios | Si negocio exige integridad de precios: contrato de precios por mercado y conciliación |
| Spring Boot 3.5 sin soporte *open source* | Restricción del enunciado ([notas de implementación](implementation-notes.md#5-riesgos-residuales)) | Al cerrar la prueba o antes de cualquier uso productivo |

---

## 8. Cómo se usa este documento

1. **Antes de una fase:** se filtran las filas 🟡 de esa fase; son los criterios de aceptación y las pruebas a escribir.
2. **En el PR:** la descripción enumera los identificadores que cubre (`RF-06, RS-01, T-03`) y la fila pasa a ✅ con
   el nombre real de la prueba.
3. **En la revisión de seguridad:** se contrasta el diff con la matriz §7.2. Una amenaza nueva añade una fila
   `T-xx`, no un comentario suelto.
4. **Al cerrar la prueba:** las filas que sigan en 🟡 o ⚪ van a "Funcionalidades no terminadas" y "Riesgos
   residuales" de las [notas de implementación](implementation-notes.md).
