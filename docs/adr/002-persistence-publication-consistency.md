# ADR-002: Consistencia entre persistencia (MongoDB) y publicación (Kafka)

- **Estado:** Aceptado
- **Fecha:** 2026-12-01
- **Ámbito:** `order-processor`

## Contexto

Por cada pedido, `order-processor` debe persistir el resultado en MongoDB y publicarlo en `orders.processed.v1`.
No hay una transacción que abarque MongoDB y Kafka: el proceso puede morir entre ambas operaciones. Además, Kafka
entrega *at-least-once*, así que el mismo evento puede llegar varias veces, incluso en paralelo durante un
rebalanceo (un consumidor "zombi" y el nuevo dueño de la partición), y pueden llegar versiones desordenadas.

El enunciado exige evitar o explicar tres estados inconsistentes: pedido persistido sin evento, evento publicado sin
pedido, y más de un efecto de negocio para el mismo pedido. También descarta "exists + save" como garantía.

## Alternativas consideradas

| Alternativa | Evaluación |
|---|---|
| Publicar primero, persistir después | **Descartada.** Si la persistencia falla, los consumidores reaccionan a un pedido que no existe en la fuente de verdad. |
| Colección `processed_events` (insertar `eventId` antes de procesar) + colección `orders` | **Descartada.** Son dos escrituras sin transacción: si el proceso muere tras marcar el evento y antes de guardar el pedido, la re-entrega lo ve como duplicado y el pedido se pierde. |
| Reclamar primero (`PROCESSING` con *lease*) | **Descartada.** Necesita expiración de *leases* y un estado intermedio más, para ahorrar llamadas HTTP solo en duplicados concurrentes (raros). |
| Transacción multi-documento de MongoDB (pedido + colección `outbox`) + *relay* | Correcta, pero requiere transacciones y un proceso *relay*. Innecesaria si el outbox cabe en el mismo documento. |
| Outbox con CDC (Debezium o Change Streams) | Correcta y desacoplada, pero añade infraestructura y operación sin ganancia de corrección en este alcance. |
| Transacciones de Kafka (*exactly-once*) | No aplica: solo cubren Kafka→Kafka; MongoDB queda fuera. |
| **Documento único por pedido con outbox embebido + escritura condicional + commit al final** | **Elegida.** |

## Decisión

### 0. Precondición de infraestructura

MongoDB funciona como *replica set* (de un nodo en Compose) con `writeConcern: majority` y lecturas de
clasificación desde el primario. Con `w:1`, un *failover* puede revertir una escritura ya confirmada cuyo evento se
publicó: eso rompería la garantía de "nunca evento sin pedido".

### 1. Un documento por pedido, `_id = orderId`

La unicidad la garantiza MongoDB: no pueden existir dos resultados para el mismo pedido.

### 2. Escritura condicional atómica como guarda de idempotencia y versión

```js
replaceOne(
  { _id: orderId,
    $or: [ { eventVersion: { $lt: v } },
           { eventVersion: v, eventId: eId, status: "TECHNICAL_FAILURE" } ] },
  { _id: orderId, ...resultado,
    publication: { status: "PENDING", eventId: outEventId, payload: outEvent } },
  { upsert: true })
```

Se usa reemplazo completo, no `$set`, para que no queden campos residuales de la versión anterior.

Si el filtro no se cumple, el `upsert` intenta insertar el mismo `_id` y MongoDB lanza E11000
(`DuplicateKeyException`). **E11000 no siempre significa "ya hay algo igual o más nuevo"**: si dos *upserts*
compiten por un pedido que aún no existe, el perdedor recibe E11000 aunque el ganador sea una versión menor.
MongoDB no reintenta este caso por su cuenta, porque el filtro no es una igualdad pura sobre `_id`. Por eso, tras
E11000 se relee el documento desde el primario:

| Documento vigente | Clasificación | Acción |
|---|---|---|
| Ahora cumple el predicado (versión menor, o mismo `eventId` en `TECHNICAL_FAILURE`) | Carrera de inserción | Reintentar la escritura condicional (máx. 3 vueltas; al agotarse, excepción transitoria y re-entrega) |
| Mismo `eventId`, estado terminal | Duplicado | Si `publication = PENDING`, republicar el payload guardado. Commit. |
| Misma versión, otro `eventId` | Conflicto del productor | DLT `VERSION_CONFLICT`. Estado intacto. Commit. |
| Versión mayor | Obsoleto | Log `STALE` + métrica. Commit. |

La lectura sirve para **clasificar**, nunca para decidir si escribir.

### 3. Fallos técnicos y resultados ya publicados

- `TECHNICAL_FAILURE` es el único estado que el **mismo** evento puede sobrescribir, para permitir el *replay*
  desde la DLT.
- Si ya existe un resultado terminal publicado (v1 `APPROVED` o `REJECTED`) y una versión nueva (v2) termina en
  `TECHNICAL_FAILURE`, **no** se reemplaza el documento. Los consumidores solo conocen v1, y borrar su *snapshot*
  haría divergir la fuente de verdad de lo publicado. En su lugar se guarda `lastTechnicalFailure`, el mensaje va a
  la DLT y un *replay* de v2 sigue cumpliendo `$lt`.
- La garantía es atómica. La ruta TF tiene **su propio filtro**, que solo puede pisar otro TF; el filtro genérico
  dejaría a un TF de v2 reemplazar el `APPROVED` de v1:
  1. `replaceOne({_id, $or:[{eventVersion:{$lt:v}, status:"TECHNICAL_FAILURE"}, {eventVersion:v, eventId:eId, status:"TECHNICAL_FAILURE"}]}, docTF, {upsert:true})`.
  2. Tras E11000: `updateOne({_id, eventVersion:{$lt:v}, status:{$in:["APPROVED","REJECTED"]}}, {$set:{lastTechnicalFailure}})`.
  3. Si el paso 2 no encuentra documento, se relee: un TF de versión menor insertado entre medias → reintentar el
     paso 1 (acotado); en otro caso → obsoleto, conflicto o duplicado.

### 4. Outbox embebido

El evento de salida (`publication.payload`) y su identificador (`publication.eventId`) se guardan **en la misma
escritura** que el resultado. Como la escritura de un documento es atómica en MongoDB, estado y evento pendiente
se confirman juntos. El `eventId` de salida se genera una sola vez: cualquier republicación es idéntica.

### 5. Publicación síncrona, marca condicional y commit al final

1. Escritura condicional con `publication.status = PENDING`.
2. `kafkaTemplate.send(...).get(15 s)` con productor idempotente, `acks=all` y `delivery.timeout.ms` de 12 s.
3. Marca **condicional**: `updateOne({ _id, "publication.eventId": outEventId, "publication.status": "PENDING" },
   { $set: { "publication.status": "PUBLISHED", ... } })`. Un proceso lento no puede marcar como publicado un
   documento que otro ya reemplazó por una versión nueva. Si no hay *match*, no se hace nada. Puede pasar por dos
   motivos, ambos inocuos:
   - una versión nueva reemplazó el documento: el evento publicado ya era obsoleto y los consumidores lo descartan
     por `eventVersion`;
   - un duplicado simultáneo ya lo marcó `PUBLISHED`: hubo una republicación idéntica, que se deduplica por `eventId`.
4. El listener retorna sin excepción → el contenedor confirma el offset (`AckMode.RECORD`, auto-commit desactivado).

**Manejo de errores en los pasos 1–3:**

- **Errores transitorios** de MongoDB o Kafka (timeouts, red, sin primario, cualquier `RetriableException` de
  Kafka y el `java.util.concurrent.TimeoutException` de `send().get()`). La causa se desenvuelve antes de clasificar
  (`ExecutionException` → `KafkaProducerException` → causa real). Ante ellos se lanza una excepción y
  `DefaultErrorHandler` con backoff exponencial (máx. 30 s) **sin límite de intentos**. Hace *seek* y reintenta el
  mismo registro. Se configura así de forma explícita porque, por defecto, al agotar los reintentos el handler
  **salta el registro y confirma su offset**, lo que perdería el pedido.
- **Errores permanentes** (registro demasiado grande, serialización, autorización, `WriteError` distinto de E11000)
  y bugs: 3 intentos en total y DLT `UNEXPECTED_ERROR`.
  - La DLT se escribe con el publicador propio del contrato (cabeceras `x-*`, sin *stack trace*), no con el
    `DeadLetterPublishingRecoverer` por defecto.

Para `TECHNICAL_FAILURE` se usa `publication.status = NOT_REQUIRED` y el mensaje original va a la DLT. Si el envío
a la DLT falla, no hay commit: la re-entrega reprocesa (el estado lo permite).

## Consecuencias

**Positivas**

- *Evento sin pedido*: imposible con la precondición de mayoría, porque siempre se persiste antes de publicar.
- *Pedido sin evento*: transitorio. El offset no se confirma hasta `PUBLISHED`, así que la re-entrega republica
  desde el documento, sin volver a llamar a las APIs ni recalcular.
- *Doble efecto de negocio*: imposible, un único documento con escritura condicional.
- Sin infraestructura adicional (ni transacciones, ni CDC, ni *relay* obligatorio).
- Los tres casos de concurrencia del enunciado y la carrera de inserción tienen un comportamiento definido y
  verificable con pruebas.

**Negativas / aceptadas**

- **Republicación idéntica posible**: si el proceso muere entre el envío a Kafka y la marca `PUBLISHED`, el evento
  sale dos veces con el mismo `eventId`. Es *at-least-once* hacia los consumidores, que deduplican por `eventId`
  (documentado en el contrato de `orders.processed.v1`).
- **`PENDING` huérfano posible**: un error permanente después del paso 1 envía el mensaje a la DLT y confirma el
  offset, dejando el documento `PENDING`. Por eso el gauge `orders_publication_pending` con alerta por antigüedad
  es parte del alcance obligatorio. El *relay* que lo resuelve automáticamente es opcional.
- **La latencia de Kafka está en el camino del consumidor**: cada pedido espera la confirmación del broker.
- **Un fallo transitorio prolongado de infraestructura bloquea la partición.** Es intencional (no se pierden ni se
  desordenan pedidos) y se compensa con alertas de *lag* y la métrica `infra_retries_total`.
- **Duplicados concurrentes pueden repetir llamadas HTTP** antes de que la escritura condicional los detecte. Es
  aceptable: las llamadas son lecturas idempotentes.
- El documento crece con el payload de salida (unos pocos KB); se puede eliminar `publication.payload` una vez
  `PUBLISHED` si el almacenamiento importa.

## Condiciones para revisar esta decisión

- Varios tópicos de salida por transición, o varios agregados por evento → evolucionar a una colección `outbox`
  escrita en transacción multi-documento y publicada por un *relay* o Change Streams.
- La latencia de publicación limita el throughput del consumidor → desacoplar la publicación con un *relay*
  asíncrono sobre los documentos `PENDING`.
- La alerta de `PENDING` se dispara con frecuencia → el *relay* deja de ser opcional.
- Los consumidores aguas abajo no pueden deduplicar → evaluar un *relay* con garantías más fuertes o CDC.
- Aparece la necesidad de *replay* masivo frecuente desde la DLT → herramienta de *replay* con control de tasa.
