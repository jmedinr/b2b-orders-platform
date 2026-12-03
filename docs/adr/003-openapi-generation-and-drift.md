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
| Anotaciones en comentarios (`swaggo/swag`) | Los comentarios se desincronizan del código igual que un YAML. Además, su soporte de OpenAPI 3.x estaba en versiones *release candidate* (a confirmar con la versión vigente). |
| `net/http` puro + construir la especificación en código con una librería de modelos OpenAPI (p. ej. `kin-openapi`) | La especificación sería una **segunda descripción** escrita a mano en Go, separada de los handlers: puede divergir igual que el YAML, y la validación de entrada seguiría siendo otro código aparte. |
| Sobrescribir el contrato desde el código sin controles | Invierte la propiedad sin red de seguridad: un cambio incompatible pasaría inadvertido. |
| **Generar desde el código + exportar en local + detectar deriva y cambios incompatibles en CI** | **Elegida.** |

## Decisión

### Generación por servicio

| Servicio | Mecanismo | Versión de OpenAPI |
|---|---|---|
| `products-api` (Go) | **Huma v2** sobre el `ServeMux` estándar de Go 1.22 (adaptador `humago`). Los tipos de entrada y salida de cada operación son *structs* de Go con etiquetas de validación; Huma deriva de ellos la especificación y valida la entrada. | 3.1 |
| `clients-api` (NestJS) | `@nestjs/swagger` a partir de los DTOs y los decoradores del controller. | La que emite la librería (3.0.x por defecto; confirmar al fijar la versión) |
| `order-processor` (opcional) | `springdoc-openapi` | 3.x |

**Se adopta el micro-framework Huma, y la elección se justifica (PDF §6).** Huma impone su firma de handler
(`func(ctx, *Input) (*Output, error)`) a cambio de una necesidad concreta: que **los mismos tipos** produzcan el
contrato, la validación de entrada y la respuesta. Lo demás sigue siendo librería estándar:

- el enrutamiento (`ServeMux`);
- el servidor y el apagado controlado (`http.Server`);
- el *middleware* (`func(http.Handler) http.Handler`);
- la propagación de `context.Context` hasta el repositorio.

El servicio de dominio no conoce Huma.

**Ejemplos en el código.** La especificación generada solo contiene los ejemplos que se declaran en el código
(etiqueta `example` en Huma, `@ApiProperty({ example })` en NestJS). Son obligatorios, porque documentan el
contrato. Los stubs WireMock del consumidor **no** dependen de ellos: se construyen desde fixtures versionadas en
`contracts/examples/http/`, escritas por el consumidor y validadas en CI contra la especificación vigente.

### Flujo

1. **Local:** `./run.sh openapi` regenera `contracts/openapi/<servicio>.yaml` desde el código, dentro de un
   contenedor y sin levantar el servidor (en Go, el subcomando `products-api openapi`).
   *Actualizado en la Fase 1:* se descartó que el servicio escribiera la especificación al arrancar
   (`OPENAPI_EXPORT_PATH`). Eso habría añadido una ruta de escritura de archivos al binario de producción, y con
   ADR-005 todo se ejecuta en contenedores, de modo que el comando explícito es más simple.
2. **Revisión:** si el código cambió el contrato, `git diff` lo muestra. El cambio viaja en el mismo PR y
   `CODEOWNERS` exige la aprobación del propietario y del consumidor.
3. **CI:**
   - El pipeline **falla si la especificación commiteada difiere** de la que genera el código. En Go lo comprueba
     una prueba del propio servicio (`TestCommittedSpecMatchesTheCode`), así que la deriva también se detecta con
     `./run.sh test` antes de abrir el PR.
   - `oasdiff breaking` contra la rama destino del PR (`release` o `main`; `scripts/check-openapi-breaking.sh`) bloquea los cambios incompatibles no versionados. **Por defecto `oasdiff`
     devuelve código 0 aunque encuentre cambios incompatibles**, así que el comando exacto es:
     ```sh
     # Se extrae todo contracts/openapi de main conservando la estructura, para que resuelvan
     # las referencias relativas ($ref: ./common/problem.yaml).
     mkdir -p /tmp/base && git archive origin/main contracts/openapi | tar -x -C /tmp/base
     spec=contracts/openapi/products-api.yaml
     if [ -f "/tmp/base/$spec" ]; then      # una especificación nueva aún no existe en main
       oasdiff breaking "/tmp/base/$spec" "$spec" --fail-on ERR
     fi
     ```
   - La imagen de `oasdiff` se fija por *digest* en CI (ver "Consecuencias"). Dos **casos canario** sobre un contrato 3.1, cada uno con una rotura
     conocida que **debe** hacer fallar el control:
     1. Volver opcional un campo obligatorio de la respuesta y eliminar un valor de un enum de entrada. Demuestra
        que `--fail-on` funciona.
     2. Una rotura que solo existe en sintaxis 3.1, por ejemplo restringir un parámetro de entrada de
        `type: ["string", "null"]` a `type: "string"`. Demuestra que la herramienta **interpreta** OpenAPI 3.1 y no
        solo lo lee.
   - Redocly lint sobre el resultado.
4. **Contenedores y producción:** el servicio nunca escribe archivos. La especificación se sirve en
   `GET /openapi.json` (y `/openapi.yaml`); la UI de documentación está desactivada.

### Transición desde los contratos escritos a mano

La primera exportación de cada servicio (Fase 1) reemplaza el YAML escrito a mano. Antes de commitearla,
`oasdiff diff` entre ambos debe mostrar **cero cambios semánticos**, o solo cambios justificados en el PR. Eso
demuestra que la implementación respeta el contrato acordado. Desde ese momento, el archivo de `contracts/` es un
artefacto generado y revisado, nunca editado a mano.

### Estándar transversal de errores

Las especificaciones generadas incluyen su propia copia del esquema de error. `contracts/openapi/common/problem.yaml`
sigue siendo el estándar de referencia. Cada servicio tiene un test que valida sus respuestas de error reales contra
ese esquema común, para que los tres no diverjan.

### Qué prueba cada test de contrato

- **Go:** validar respuestas contra una especificación generada desde los mismos tipos sería tautológico. Se valida
  solo lo que **no** sale de esos tipos: los errores, contra `common/problem.yaml`.
- **NestJS:** los decoradores pueden no coincidir con lo que el servicio realmente devuelve, así que sí se validan
  las respuestas reales contra la especificación generada.

## Consecuencias

**Positivas**

- El contrato no puede desincronizarse del código sin que CI lo detecte.
- El desarrollador no mantiene un YAML a mano. Los cambios de contrato son visibles en `git diff` y pasan por revisión.
- En Go, Huma también valida la entrada (patrón de `productId`, enum de `market`) a partir de la misma definición
  que genera el contrato: una sola fuente para documentación y validación.

**Negativas / a vigilar**

- Una dependencia más en `products-api`. Sigue justificándose frente a "no se exige framework": resuelve la
  generación del contrato, que la librería estándar no cubre.
- **Ajustes obligatorios de Huma** para cumplir el contrato acordado, cada uno cubierto por un test del handler:
  - Los errores de validación salen con estado 422 por defecto y el contrato fija 400. Hay que personalizar la
    construcción de errores para emitir RFC 9457 con `code`, `correlationId` y `timestamp`.
  - `huma.NewError` no recibe el contexto de la petición, así que no puede rellenar `correlationId`. Se usa la
    variante con contexto si la versión fijada la ofrece (`NewErrorWithContext`, a confirmar), o un
    transformador o *middleware* que complete el campo.
  - La configuración por defecto añade un campo `$schema` a los cuerpos de respuesta y una cabecera `Link`. Se
    desactivan; si no, la primera exportación ya no sería idéntica al contrato acordado.

  *Resuelto en la Fase 1 con Huma v2.41.0* (detalle en las [notas de implementación](../implementation-notes.md)):
  `huma.NewError` se reemplaza una sola vez por un constructor de `Problem` (422 → 400 `INVALID_PARAMETER`, y los
  5xx sin la causa). `NewErrorWithContext` existe, pero los errores que devuelve el handler no pasan por él, así que
  un **transformador** completa `correlationId`, `instance` y `timestamp` en todas las respuestas de error. Se
  vacían los `CreateHooks` (sin `$schema` ni `Link`) y se desactivan las rutas `/docs` y `/schemas`. La primera
  exportación no tiene cambios incompatibles frente al contrato escrito a mano (`oasdiff breaking`); las
  diferencias que quedan son de documentación (descripciones, ejemplos por propiedad, `explode: false`).
- **Soporte de OpenAPI 3.1 en `oasdiff`: verificado el 2026-12-02** sobre el contrato real de `products-api`, con la
  imagen `tufin/oasdiff@sha256:5e6d21b8a51c7154c8a50ea794bec1e6e5b1a5f9d4e3fded3637391b9ff75da2` (versión `079357f`):

  | Caso | Detección | Código de salida |
  |---|---|---|
  | Campo obligatorio de respuesta pasa a opcional + valor eliminado de un enum, con `--fail-on ERR` | `response-property-became-optional`, `request-parameter-enum-value-removed` | 1 |
  | El mismo caso **sin** `--fail-on` | Los mismos errores | **0** (confirma que el flag es imprescindible) |
  | Solo 3.1: parámetro `type: ["string", "null"]` → `type: "string"` | `request-parameter-became-not-nullable` | 1 |
  | Control: especificaciones idénticas | Sin cambios | 0 |

  CI usa esa imagen fijada por *digest* y conserva ambos canarios: una actualización de la herramienta que pierda
  soporte de 3.1 se detecta igual. Si eso ocurre, la alternativa es exportar en 3.0.3 (Huma ofrece una salida
  degradada a 3.0, a confirmar en la versión fijada).
- **Ajustes de `@nestjs/swagger` 11.4.8** para cumplir el contrato acordado, cada uno cubierto por una prueba:
  - La versión de OpenAPI se fija con `DocumentBuilder.setOpenAPIVersion('3.1.0')`; la librería solo cambia la
    etiqueta, y el subconjunto que usamos (sin `nullable`) es válido en 3.1. `oasdiff` y Redocly lo aceptan.
  - Añade por defecto una etiqueta por controlador (`autoTagControllers: false`) y prefija el `operationId` con el
    nombre del controlador (`operationIdFactory`).
  - No hay opción de clase para `additionalProperties: true`, que el contrato exige para tolerar campos nuevos:
    se fija al construir el documento. `security: []` se fija igual.
  - No genera `components/responses` ni `$ref` a `common/problem.yaml`: cada operación declara sus errores en línea
    con el mismo esquema `Problem`. La equivalencia con el estándar común la prueba un test que valida los errores
    reales contra `common/problem.yaml`.

  *Resuelto en la Fase 1 con `@nestjs/swagger` 11.4.8*: la primera exportación no tiene cambios incompatibles frente
  al contrato escrito a mano (`scripts/check-openapi-breaking.sh origin/release`); quedan diferencias de
  documentación (respuestas en línea, ejemplos por propiedad).
- El formato del YAML lo decide el generador: los *diffs* pueden ser ruidosos (orden, estilo), aunque no haya cambio
  semántico. `oasdiff` es el juez del significado; `git diff` solo detecta que algo cambió.
- `clients-api` y `products-api` pueden emitir versiones de OpenAPI distintas (3.0 frente a 3.1).
  - Redocly lint ya valida los contratos 3.1 actuales.
  - Para `oasdiff`, ver el punto anterior.

## Condiciones para revisar esta decisión

- Varios consumidores externos dependen del contrato y necesitan el contrato antes que la implementación → volver a
  *contract-first* estricto con generación de servidor (`oapi-codegen`, `openapi-generator`).
- Los *diffs* de formato generan fricción constante en los PR → normalizar la salida (orden y formato) antes de exportar.
- Huma limita algo que el servicio necesita de `net/http` → aislar esas rutas fuera de Huma o reconsiderar la dependencia.
