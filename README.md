# B2B Orders Platform

Plataforma de procesamiento de pedidos B2B para distribuidores de Latinoamérica (MX, CO, PE).

```
Kafka (orders.created.v1) → order-processor (Java 21 / Spring Boot 3)
                               ├─→ products-api (Go)
                               ├─→ clients-api (NestJS)
                               ├─→ MongoDB
                               └─→ Kafka (orders.processed.v1 | orders.processing.dlt)
```

> **Estado:** en construcción incremental. Este README se completa al cerrar el alcance obligatorio
> (requisitos, ejecución, pruebas, evento de ejemplo, verificación, configuración, limitaciones y uso de IA).

## Estructura

| Ruta | Contenido |
|---|---|
| `docs/architecture-proposal.md` | Propuesta de arquitectura (escrita antes de implementar) |
| `docs/adr/` | Architecture Decision Records |
| `docs/technical-leadership.md` | Plan de conducción para un equipo de 4 personas |
| `contracts/` | Contratos: OpenAPI de las APIs internas y JSON Schemas de los eventos |
| `order-processor/` | Worker y núcleo de negocio (Java 21, Spring Boot 3, hexagonal) |
| `products-api/` | Catálogo de productos (Go, `net/http`) |
| `clients-api/` | Clientes / distribuidores (NestJS, TypeScript estricto) |
