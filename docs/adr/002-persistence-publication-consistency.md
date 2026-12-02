# ADR-002: Consistencia entre persistencia (MongoDB) y publicación (Kafka)

- **Estado:** Aceptado
- **Fecha:** 2026-12-01
- **Ámbito:** `order-processor`

## Contexto

Por cada pedido, `order-processor` debe persistir el resultado en MongoDB y publicarlo en `orders.processed.v1`.
No hay una transacción que abarque MongoDB y Kafka: el proceso puede morir entre ambas operaciones. Además, Kafka
entrega *at-least-once*, así que el mismo evento puede llegar varias veces, incluso en paralelo durante un
rebalanceo, y pueden llegar versiones desordenadas.

El enunciado exige evitar o explicar tres estados inconsistentes: pedido persistido sin evento, evento publicado sin
pedido, y más de un efecto de negocio para el mismo pedido. También descarta "exists + save" como garantía.

## Alternativas consideradas

| Alternativa | Evaluación |
|---|---|
| Publicar primero, persistir después | **Descartada.** Si la persistencia falla, los consumidores reaccionan a un pedido que no existe en la fuente de verdad. |
| Colección `processed_events` (insertar `eventId` antes de procesar) + colección `orders` | **Descartada.** Son dos escrituras sin transacción: si el proceso muere tras marcar el evento y antes de guardar el pedido, la re-entrega lo ve como duplicado y el pedido se pierde. |
| Reclamar primero (`PROCESSING` con *lease*) | **Descartada.** Necesita expiración de *leases* y un estado intermedio más, para ahorrar llamadas HTTP solo en duplicados concurrentes (raros). |
| Transacción multi-documento de MongoDB (pedido + colección `outbox`) + *relay* | Correcta, pero requiere *replica set*, transacciones y un proceso *relay*. Innecesaria si el outbox cabe en el mismo documento. |
| Outbox con CDC (Debezium o Change Streams) | Correcta y desacoplada, pero añade infraestructura y operación sin ganancia de corrección en este alcance. |
| Transacciones de Kafka (*exactly-once*) | No aplica: solo cubren Kafka→Kafka; MongoDB queda fuera. |
| **Documento único por pedido con outbox embebido + escritura condicional + commit al final** | **Elegida.** |

## Decisión

### 1. Un documento por pedido, `_id = orderId`

La unicidad la garantiza MongoDB: no pueden existir dos resultados para el mismo pedido.

### 2. Escritura condicional atómica como guarda de idempotencia y versión

```js
updateOne(
  { _id: orderId,
    $or: [ { eventVersion: { $lt: v } },
           { eventVersion: v, eventId: eId, status: "TECHNICAL_FAILURE" } ] },
  { $set: { ...resultado, publication: { status: "PENDING", eventId: outEventId, payload: outEvent } } },
  { upsert: true })
```

Si el documento existe y no cumple el filtro, el `upsert` choca con `_id` y MongoDB lanza `DuplicateKeyException`.
Solo entonces se lee el documento vigente para **clasificar** el caso:

| Documento vigente | Clasificación | Acción |
|---|---|---|
| Mismo `eventId` | Duplicado | Si `publication = PENDING`, republicar el payload guardado. Commit. |
| Misma versión, otro `eventId` | Conflicto del productor | DLT `VERSION_CONFLICT`. Estado intacto. Commit. |
| Versión mayor | Obsoleto | Log `STALE` + métrica. Commit. |

`TECHNICAL_FAILURE` es el único estado que el **mismo** evento puede sobrescribir, para permitir el *replay* desde la DLT.

### 3. Outbox embebido

El evento de salida (`publication.payload`) y su identificador (`publication.eventId`) se guardan **en la misma
escritura** que el resultado. Como la escritura de un documento es atómica en MongoDB, estado y evento pendiente
se confirman juntos. El `eventId` de salida se genera una sola vez: cualquier republicación es idéntica.

### 4. Publicación síncrona y commit al final

1. Escritura condicional con `publication.status = PENDING`.
2. `kafkaTemplate.send(...).get(timeout)` con productor idempotente y `acks=all`.
3. `publication.status = PUBLISHED`.
4. El listener retorna sin excepción → el contenedor confirma el offset (`AckMode.RECORD`, auto-commit desactivado).

Ante un fallo de MongoDB o de Kafka en los pasos 1–3 se lanza una excepción. El `DefaultErrorHandler` hace *seek*
y reintenta el mismo registro con backoff exponencial **sin límite de intentos**. Se configura así de forma
explícita porque, por defecto, al agotar los reintentos el handler **salta el registro y confirma su offset**, lo
que perdería el pedido.

Para `TECHNICAL_FAILURE` se usa `publication.status = NOT_REQUIRED` y el mensaje original va a la DLT. Si el envío
a la DLT falla, no hay commit: la re-entrega reprocesa (el estado lo permite).

## Consecuencias

**Positivas**

- *Evento sin pedido*: imposible, siempre se persiste antes de publicar.
- *Pedido sin evento*: solo transitorio. El offset no se confirma hasta `PUBLISHED`, así que la re-entrega republica
  desde el documento, sin volver a llamar a las APIs ni recalcular.
- *Doble efecto de negocio*: imposible, un único documento con escritura condicional.
- Sin infraestructura adicional (ni transacciones, ni CDC, ni *relay* obligatorio).
- Los tres casos de concurrencia del enunciado tienen un comportamiento definido y verificable con pruebas.

**Negativas / aceptadas**

- **Republicación idéntica posible**: si el proceso muere entre el envío a Kafka y la marca `PUBLISHED`, el evento
  sale dos veces con el mismo `eventId`. Es *at-least-once* hacia los consumidores, que deduplican por `eventId`
  (documentado en el contrato de `orders.processed.v1`).
- **La latencia de Kafka está en el camino del consumidor**: cada pedido espera la confirmación del broker.
- **Un fallo prolongado de infraestructura bloquea la partición.** Es intencional (no se pierden ni se desordenan
  pedidos) y se compensa con alertas de *lag*.
- **Duplicados concurrentes pueden repetir llamadas HTTP** antes de que la escritura condicional los detecte. Es
  aceptable: las llamadas son lecturas idempotentes.
- El documento crece con el payload de salida (unos pocos KB); se puede eliminar `publication.payload` una vez
  `PUBLISHED` si el almacenamiento importa.

## Condiciones para revisar esta decisión

- Varios tópicos de salida por transición, o varios agregados por evento → evolucionar a una colección `outbox`
  escrita en transacción multi-documento y publicada por un *relay* o Change Streams.
- La latencia de publicación limita el throughput del consumidor → desacoplar la publicación con un *relay*
  asíncrono sobre los documentos `PENDING`.
- Los consumidores aguas abajo no pueden deduplicar → evaluar un *relay* con garantías más fuertes o CDC.
- Aparece la necesidad de *replay* masivo frecuente desde la DLT → herramienta de *replay* con control de tasa.
