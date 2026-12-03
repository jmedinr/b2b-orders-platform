# Prueba de carga pequeña (guía §18, opcional)

Publica N pedidos válidos con identificadores únicos a un ritmo controlado en `orders.created.v1`, lee los resultados de `orders.processed.v1` y
`orders.processing.dlt`, y calcula rendimiento y latencia. No forma parte de la suite de regresión ni de CI.

## Cómo ejecutarla

```sh
./run.sh staging                 # o ./run.sh up; el entorno debe estar en marcha y SIN inyección de fallos
./run.sh load staging            # 1000 pedidos a 50 pedidos/s
LOAD_ORDERS=1000 LOAD_RATE=100 LOAD_TIMEOUT_S=180 ./run.sh load staging
```

| Variable | Defecto | Significado |
|---|---|---|
| `LOAD_ORDERS` | 1000 | Pedidos a publicar |
| `LOAD_RATE` | 50 | Pedidos por segundo (publicados en lotes cada 100 ms) |
| `LOAD_TIMEOUT_S` | 120 | Espera máxima de resultados tras publicar el último pedido |

Nunca contra production (`run.sh` lo rechaza). Corre en el contenedor `qa-e2e` (excepción RS-10, ver el modelo de amenazas). Código: `e2e/src/load/load-test.ts`.
Código de salida distinto de 0 si hay mensajes en la DLT o faltan resultados al agotar el tiempo.

## Cómo leer las cifras

- **Throughput (orders/s):** pedidos procesados / tiempo desde la primera publicación hasta el último resultado. Si es menor que `LOAD_RATE`, el
  sistema no sigue el ritmo ofrecido.
- **Latencia p50/p95/p99 (ms):** `occurredAt` del pedido (instante de creación en el cliente de carga) hasta que el cliente lee el resultado. Incluye
  Kafka, el procesamiento (consultas a clients-api/products-api, MongoDB) y la lectura del resultado. Mismo reloj (mismo host), así que no hay desfase.
  p99 alto con p50 bajo indica colas puntuales; los tres crecen juntos cuando se satura.
- **Errores / DLT:** mensajes de esta ejecución en `orders.processing.dlt`. Con pedidos válidos debe ser 0.
- **Lag del consumidor:** mensajes de `orders.created.v1` aún sin confirmar por el grupo `order-processor` al terminar. Debe ser 0 (o tender a 0): un lag
  que no baja significa que el consumo no alcanza el ritmo.

## Informe (plantilla)

Rellenar tras una ejecución en staging.

| Campo | Valor |
|---|---|
| Fecha / commit | |
| Entorno / máquina (CPU, RAM) | |
| `LOAD_ORDERS` / `LOAD_RATE` | |
| Publicados / procesados / faltantes | |
| Throughput (orders/s) | |
| Latencia p50 / p95 / p99 (ms) | |
| Errores / DLT | |
| Lag del consumidor al final | |
| Observaciones (CPU de order-processor, GC, particiones) | |
