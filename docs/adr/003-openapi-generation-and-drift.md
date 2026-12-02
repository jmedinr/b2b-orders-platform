# ADR-003: OpenAPI generada desde el código, exportada en local y verificada en CI

- **Estado:** Aceptado
- **Fecha:** 2026-12-01
- **Ámbito:** `products-api`, `clients-api` (y `order-processor` si expone `GET /orders/{orderId}`)

## Contexto

Los contratos HTTP se acordaron *contract-first* en `contracts/openapi/` antes de programar, para que los equipos
avanzaran en paralelo. Un contrato escrito a mano tiene un problema conocido: **se desincroniza del código**. El
servicio cambia un campo, nadie actualiza el YAML y el consumidor descubre la diferencia en producción.

Requisito del equipo: al ejecutar un servicio en local, su OpenAPI debe actualizarse sola desde el código. Al
mismo tiempo no se puede perder el control de propiedad: un cambio de contrato debe ser visible y aprobado.

Restricción adicional: `products-api` usa la librería estándar `net/http` de Go, que no genera OpenAPI.

## Alternativas consideradas

| Alternativa | Evaluación |
|---|---|
| Contrato a mano + test que valida respuestas reales contra él (Go: `kin-openapi`) | Detecta divergencias, pero el contrato **no** se actualiza desde el código. No cumple el requisito. |
| Generar el servidor desde el contrato (`oapi-codegen` en Go) | Mantiene el contrato como fuente, pero la dirección es la inversa a la pedida: el código no actualiza la especificación. |
| Anotaciones en comentarios (`swaggo/swag`) | Soporte de OpenAPI 3.x todavía en versiones *release candidate*; los comentarios se desincronizan del código igual que un YAML. |
| Sobrescribir el contrato desde el código sin controles | Invierte la propiedad sin red de seguridad: un cambio incompatible pasaría inadvertido. |
| **Generar desde el código + exportar en local + detectar deriva y cambios incompatibles en CI** | **Elegida.** |

## Decisión

### Generación por servicio

| Servicio | Mecanismo | Versión de OpenAPI |
|---|---|---|
| `products-api` (Go) | **Huma v2** sobre el `ServeMux` estándar de Go 1.22 (adaptador `humago`). Los tipos de entrada y salida de cada operación son *structs* de Go con etiquetas de validación; Huma deriva de ellos la especificación y valida la entrada. | 3.1 |
| `clients-api` (NestJS) | `@nestjs/swagger` a partir de los DTOs y los decoradores del controller. | La que emite la librería (3.0.x) |
| `order-processor` (opcional) | `springdoc-openapi` | 3.x |

Huma se adopta por una necesidad concreta (contrato generado y validado desde los tipos), no como framework web.
El enrutamiento sigue siendo `net/http`, y el *middleware* sigue siendo `func(http.Handler) http.Handler`.

### Flujo

1. **Local:** cuando la variable `OPENAPI_EXPORT_PATH` está definida (la fijan `make run` y `npm run start:dev`),
   el servicio escribe su especificación en `contracts/openapi/<servicio>.yaml` al arrancar. También hay un comando
   que exporta sin levantar el servidor (`make openapi`, `npm run openapi:export`).
2. **Revisión:** si el código cambió el contrato, `git diff` lo muestra. El cambio viaja en el mismo PR y
   `CODEOWNERS` exige la aprobación del propietario y del consumidor.
3. **CI:**
   - Se regenera la especificación y el pipeline **falla si difiere** de la commiteada (`git diff --exit-code contracts/openapi/`).
   - `oasdiff breaking` contra `main` bloquea los cambios incompatibles no versionados.
   - Redocly lint sobre el resultado.
4. **Contenedores y producción:** `OPENAPI_EXPORT_PATH` no se define y el servicio nunca escribe archivos. La
   especificación se sirve en `GET /openapi.json`; la UI de documentación solo se activa en desarrollo.

### Transición desde los contratos escritos a mano

La primera exportación de cada servicio (Fase 1) reemplaza el YAML escrito a mano. Antes de commitearla,
`oasdiff diff` entre ambos debe mostrar **cero cambios semánticos**, o solo cambios justificados en el PR. Eso
demuestra que la implementación respeta el contrato acordado. Desde ese momento, el archivo de `contracts/` es un
artefacto generado y revisado, nunca editado a mano.

### Estándar transversal de errores

Las especificaciones generadas incluyen su propia copia del esquema de error. `contracts/openapi/common/problem.yaml`
sigue siendo el estándar de referencia. Cada servicio tiene un test que valida sus respuestas de error reales contra
ese esquema común, para que los tres no diverjan.

## Consecuencias

**Positivas**

- El contrato no puede desincronizarse del código sin que CI lo detecte.
- El desarrollador no mantiene un YAML a mano. Los cambios de contrato son visibles en `git diff` y pasan por revisión.
- En Go, Huma también valida la entrada (patrón de `productId`, enum de `market`) a partir de la misma definición
  que genera el contrato: una sola fuente para documentación y validación.

**Negativas / a vigilar**

- Una dependencia más en `products-api`. Sigue justificándose frente a "no se exige framework": resuelve la
  generación del contrato, que la librería estándar no cubre.
- Huma devuelve sus propios errores de validación (con estado 422 por defecto en algunos casos). Hay que
  personalizar la construcción de errores (`huma.NewError`) para emitir el contrato RFC 9457 con `code`,
  `correlationId` y `timestamp`, y el estado 400 que fija el contrato. Se verifica con un test del handler.
- El formato del YAML lo decide el generador: los *diffs* pueden ser ruidosos (orden, estilo), aunque no haya cambio
  semántico. `oasdiff` es el juez del significado; `git diff` solo detecta que algo cambió.
- `clients-api` y `products-api` pueden emitir versiones de OpenAPI distintas (3.0 frente a 3.1). Es aceptable:
  `oasdiff` y Redocly soportan ambas.

## Condiciones para revisar esta decisión

- Varios consumidores externos dependen del contrato y necesitan el contrato antes que la implementación → volver a
  *contract-first* estricto con generación de servidor (`oapi-codegen`, `openapi-generator`).
- Los *diffs* de formato generan fricción constante en los PR → normalizar la salida (orden y formato) antes de exportar.
- Huma limita algo que el servicio necesita de `net/http` → aislar esas rutas fuera de Huma o reconsiderar la dependencia.
