# Prueba de carga pequeña

Publica pedidos válidos con identificadores únicos a un ritmo fijo en `orders.created.v1`, lee los resultados de
`orders.processed.v1` y `orders.processing.dlt`, y calcula rendimiento y latencia. No forma parte de la suite de
regresión ni de CI. Código: [`e2e/src/load/load-test.ts`](../e2e/src/load/load-test.ts).

## Cómo ejecutarla

```sh
./run.sh up                      # o ./run.sh staging; el entorno debe estar en marcha y sin inyección de fallos
./run.sh load                    # dev: 1000 pedidos a 50 pedidos/s
./run.sh load staging            # igual, contra staging
LOAD_ORDERS=2000 LOAD_RATE=100 LOAD_TIMEOUT_S=180 ./run.sh load staging
```

| Variable | Defecto | Significado |
|---|---|---|
| `LOAD_ORDERS` | 1000 | Pedidos a publicar |
| `LOAD_RATE` | 50 | Pedidos por segundo |
| `LOAD_TIMEOUT_S` | 120 | Espera máxima de resultados tras publicar el último pedido |

`./run.sh load` rechaza `production` y se niega si la inyección de fallos está activa. Se ejecuta en el contenedor
`qa-e2e` (excepción RS-10 de [requisitos](requirements-and-threat-model.md)). Sale con código distinto de 0 si hay
mensajes en la DLT o faltan resultados al agotar el tiempo.

## Cómo leer las cifras

- **Throughput (orders/s):** pedidos procesados / tiempo desde la primera publicación hasta el último resultado.
  Si es menor que `LOAD_RATE`, el sistema no sigue el ritmo ofrecido y se acumula backlog.
- **Latencia p50/p95/p99 (ms):** desde `occurredAt` del pedido (creado por el cliente de carga) hasta que el cliente
  lee el resultado. Incluye Kafka, el procesamiento y la lectura. Mismo host, mismo reloj.
- **Errores / DLT:** mensajes de la ejecución en `orders.processing.dlt`. Con pedidos válidos debe ser 0.
- **Lag del consumidor:** mensajes de `orders.created.v1` sin confirmar por el grupo `order-processor` al terminar.

## Resultados

Una única ejecución, documentada aquí. No se repite: las cifras son de esa ejecución.

| Campo | Valor |
|---|---|
| Fecha | 2026-12-03 |
| Entorno | staging (`./run.sh staging`, sin inyección de fallos) |
| Carga | 1000 pedidos a 50 pedidos/s; publicación completa en 19.9 s |
| Procesados / faltantes | 1000 / 0 |
| Throughput | 17.2 pedidos/s (primera publicación → último resultado) |
| Latencia p50 / p95 / p99 | 21 014 ms / 38 331 ms / 38 821 ms (`occurredAt` → lectura del resultado) |
| Errores / DLT | 0 |
| Lag del consumidor al final | 0 |

### Análisis

- **Capacidad sostenida ≈ 17 pedidos/s, por debajo de los 50 pedidos/s de entrada.** Los 1000 pedidos se procesan en
  ~58 s mientras el cliente los publica en 19.9 s: el backlog crece durante la carga y explica la latencia (p50 ≈ 21 s).
  No hubo pérdidas: no hay pedidos faltantes, no hay DLT y el lag llega a 0.
- **Cuello de botella:** el procesamiento es secuencial dentro de cada partición (3 particiones, `KAFKA_CONCURRENCY=3`).
  Cada pedido hace 3 llamadas HTTP (cliente y productos en paralelo, hasta 8 a la vez), 2 escrituras con
  `w: majority` en MongoDB (`PENDING` y `PUBLISHED`) y un envío síncrono a Kafka. Derivado de la medida: 58 s × 3
  particiones / 1000 pedidos ≈ 170 ms de trabajo por pedido y partición.
- **Escalado previsto (no medido):**
  1. más particiones en `orders.created.v1` (`TOPIC_PARTITIONS`) y más instancias de `order-processor`, hasta una
     instancia por partición; cambiar particiones altera el reparto por clave y exige decisión explícita;
  2. caché de productos (`PRODUCT_CACHE_TTL`) para reducir llamadas HTTP repetidas;
  3. publicación por lotes o escrituras agrupadas, con el coste de complicar la consistencia de
     [ADR-002](adr/002-persistence-publication-consistency.md).
- **Conclusión:** bajo esta carga el sistema no pierde pedidos ni deja DLT, pero no sostiene 50 pedidos/s con la
  configuración por defecto. La cifra válida de capacidad es 17 pedidos/s.

### Reproducir

```sh
./run.sh up && ./run.sh load
```

Las cifras dependen del hardware y de la configuración: anota CPU, RAM y `TOPIC_PARTITIONS` junto al resultado.
