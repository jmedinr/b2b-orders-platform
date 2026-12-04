# ADR-001: Modelo de concurrencia y procesamiento del worker

- **Estado:** Aceptado
- **Fecha:** 2026-12-01
- **Ámbito:** `order-processor`

## Contexto

`order-processor` consume `orders.created.v1` y, por cada pedido, hace una llamada a `clients-api` y una por cada
producto a `products-api`, aplica reglas deterministas, escribe en MongoDB y publica en Kafka. El trabajo está
dominado por **espera de red** (I/O-bound); el cálculo es despreciable.

Restricciones:

- El orden por `orderId` importa: una versión vieja no puede procesarse después de una nueva.
- Un mensaje no puede tardar tanto que Kafka expulse al consumidor del grupo (`max.poll.interval.ms`).
- El equipo debe poder depurar y mantener el código; la trazabilidad por `orderId`/`eventId` en logs es obligatoria.
- Java 21 y Spring Boot 3.x son obligatorios.

## Alternativas consideradas

| Alternativa | A favor | En contra |
|---|---|---|
| **Reactivo** (WebFlux + Reactor + `WebClient`) | Muy pocos hilos; *backpressure* nativo | Alta carga cognitiva; *stack traces* poco útiles; el contexto de logs (MDC) requiere propagación manual; riesgo de bloquear un *event loop* con una llamada bloqueante accidental. El driver reactivo de MongoDB y Reactor Kafka añaden aún más superficie. |
| **Platform threads con pool fijo** | Imperativo y conocido | Cada llamada HTTP en espera ocupa un hilo de SO; el paralelismo por pedido queda limitado por el tamaño del pool, que hay que dimensionar y vigilar |
| **Virtual threads** (Java 21) + `RestClient` síncrono | Código imperativo y lineal; esperar red es barato; el MDC sigue siendo un `ThreadLocal` y basta con copiarlo al lanzar cada tarea, sin propagación reactiva | *Pinning* si una librería bloquea dentro de `synchronized` (Java 21); los virtual threads **no** limitan la concurrencia por sí solos |

## Decisión

Dos niveles de concurrencia, cada uno con su mecanismo:

1. **Entre pedidos — particiones de Kafka.** Clave `orderId`; `concurrency` del listener = número de particiones.
   Dentro de una partición el procesamiento es secuencial. El throughput escala agregando particiones e
   instancias, no hilos.
2. **Dentro de un pedido — virtual threads.** `spring.threads.virtual.enabled=true` y un
   `Executors.newVirtualThreadPerTaskExecutor()` usado con *try-with-resources* para lanzar en paralelo la consulta
   del cliente y las de productos. Un `Semaphore` limita a 8 las llamadas simultáneas a `products-api` por pedido.
   Al cerrar el *executor* (éxito, error o presupuesto agotado) se cancelan las tareas pendientes.
   El *executor*, el semáforo y el presupuesto de 10 s viven en la **capa de aplicación** (`ProcessOrderService`),
   que solo usa `java.util.concurrent`, no Spring. Los puertos de catálogo consultan un producto por llamada y no
   conocen la concurrencia. Los reintentos quedan dentro del adaptador HTTP.

Parámetros asociados (detalle en la propuesta, §5):

- HTTP: timeout de conexión 500 ms, de lectura 1.5 s, 3 intentos con backoff exponencial y jitter, y un presupuesto
  de 10 s por pedido como *deadline* duro.
- MongoDB: `timeoutMS` de 5 s.
- Productor Kafka: `send().get(15 s)`.
- `max.poll.records=3`: el peor caso es ≈ 65 s por registro (HTTP, escrituras con reintento por E11000 y
  publicación), unos 195 s por lote, por debajo de los 300 s de `max.poll.interval.ms`.

Se descarta `StructuredTaskScope`: en Java 21 es *preview* y exige `--enable-preview`.

La concurrencia **no** es la defensa contra duplicados ni carreras: la partición reduce la probabilidad, pero la
garantía está en la escritura condicional de MongoDB ([ADR-002](002-persistence-publication-consistency.md)).

## Consecuencias

**Positivas**

- Código imperativo: un *stack trace* cuenta la historia completa de un pedido.
- El MDC (`orderId`, `eventId`, `correlationId`) se copia explícitamente a cada tarea paralela y no hace falta
  propagación reactiva.
- La latencia de un pedido se acerca a la de su llamada más lenta, no a la suma de todas.

**Negativas / a vigilar**

- *Pinning*: en Java 21 un virtual thread que bloquea dentro de `synchronized` retiene su *carrier thread*. Se
  evita `synchronized` alrededor de I/O en código propio (usar `ReentrantLock`) y se mide en pruebas con
  `-Djdk.tracePinnedThreads=short`.
- El paralelismo entre pedidos está acotado por el número de particiones. Es una decisión consciente: preserva el
  orden por pedido.
- Una partición bloqueada (por ejemplo, MongoDB caído) detiene todos los pedidos de esa partición. Es el precio de
  no saltar mensajes; se mitiga con alertas de *lag*.

## Actualización 2026-12-03

La implementación precisó dos puntos de la decisión; el modelo (virtual threads, imperativo, semáforo) no cambia:

- **Cliente HTTP:** Spring `RestClient` síncrono sobre `JdkClientHttpRequestFactory` (cliente HTTP del JDK), con
  cuerpo acotado a 64 KiB y sin redirecciones.
- **Ubicación:** el *executor* de hilos virtuales, el `Semaphore` de 8 llamadas y el presupuesto de 10 s viven en el
  **adaptador HTTP** (`HttpEnrichmentAdapter`, con los reintentos en `ApiCaller`), no en `ProcessOrderService`. La
  aplicación depende de un único `OrderEnrichmentPort` que devuelve cliente y productos juntos o falla; no usa
  `java.util.concurrent` para esto. El MDC se copia a cada tarea (`MDC.getCopyOfContextMap()`).
- Los puntos 3 y 4 de «Dentro de un pedido» (puertos de catálogo por producto, ubicación en `ProcessOrderService`)
  quedan superados por esto.

## Condiciones para revisar esta decisión

- Las métricas muestran *pinning* frecuente en librerías de terceros que degrada el throughput → evaluar Java 24+
  (JEP 491 elimina el pinning por `synchronized`) o aislar esa librería en un pool de platform threads.
- El volumen exige más paralelismo del que permiten las particiones y no se pueden agregar más → procesar en
  paralelo **por clave** dentro de una partición (p. ej. Confluent Parallel Consumer).
- Se requiere *backpressure* fino o procesamiento de *streams* con ventanas → reevaluar un modelo reactivo o
  Kafka Streams.
