# Notas de implementación

Registro vivo de lo que ocurrió al construir la solución frente a lo planeado en
[`architecture-proposal.md`](architecture-proposal.md). Se actualiza en cada incremento, no al final.

## 1. Diferencias entre la propuesta inicial y la implementación

| Fecha | Propuesta | Implementación | Motivo |
|---|---|---|---|
| 2026-12-02 | Fase 1 empezaba por los servicios satélite; Docker Compose llegaba al final de esa fase (§12). | Antes de la Fase 1 se construye un **esqueleto desplegable** (*walking skeleton*): Kafka, MongoDB y los tres servicios en contenedores, cada uno solo con *healthcheck*. | El equipo pidió simular el despliegue desde el principio. Cada fase siguiente añade funcionalidad sobre una topología que ya arranca, y los problemas de integración (red, puertos, orden de arranque, imágenes) aparecen el primer día en vez de al final. |

## 2. Nueva evidencia o restricciones encontradas

| Fecha | Hallazgo | Consecuencia |
|---|---|---|
| 2026-12-02 | `oasdiff breaking` devuelve código 0 aunque detecte cambios incompatibles, salvo con `--fail-on ERR`. Verificado con la imagen oficial; soporta OpenAPI 3.1. | CI usa `--fail-on ERR` y casos canario ([ADR-003](adr/003-openapi-generation-and-drift.md)). |
| 2026-12-02 | El miembro del *replica set* se anuncia como `mongodb:27017`, que no resuelve desde el host. | Desde el host se conecta con `directConnection=true` (documentado en el README). |
| 2026-12-02 | `kafka-topics.sh --describe` no acepta varios `--topic`. | El script de provisión describe con un patrón (`orders\..*`). |
| 2026-12-02 | La imagen *distroless* de `products-api` no tiene shell, `curl` ni `wget`. | El binario incluye el subcomando `healthcheck`, que Compose usa como sonda. |
| 2026-12-02 | `go test -race` requiere cgo, que no está disponible en Windows sin compilador de C. | El detector de carreras se ejecuta dentro de un contenedor Linux (también en CI). |
| 2026-12-02 | Atar `http.Server.BaseContext` a la señal de apagado cancelaría las peticiones en curso al empezar el drenaje. | El contexto de las peticiones es independiente; `Shutdown` drena con su propio timeout. |

## 3. Deuda técnica consciente

*(se completa a medida que se implementa)*

## 4. Funcionalidades no terminadas

*(se completa a medida que se implementa)*

## 5. Riesgos residuales

*(se completa a medida que se implementa)*

## 6. Siguiente cambio con más tiempo

*(se completa al cerrar el alcance obligatorio)*
