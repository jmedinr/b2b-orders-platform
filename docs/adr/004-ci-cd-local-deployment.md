# ADR-004: CI/CD con GitHub Actions y despliegue automático en el Docker local

- **Estado:** Reemplazado por [ADR-005](005-simplified-local-delivery.md) el 2026-12-02.
- **Fecha:** 2026-12-02

## Resumen

Se quiso que cada cambio se probara y se desplegara solo en el Docker local. El diseño: CI en runners de GitHub;
imágenes publicadas en GHCR; promoción de staging a production por *digest* y etiqueta `verified-tree-<hash>`; y un
runner propio, efímero y solo de despliegue, con un *hook* que rechazaba cualquier job ajeno a `deploy.yml`.

## Por qué se abandonó

- **Solo servía al dueño del repositorio:** el runner está atado a una cuenta y a una máquina; un evaluador que clona
  el repositorio no puede usarlo.
- **Incompatible con un repositorio público**, que es como se entrega: un PR podría intentar ejecutar código en el
  runner propio.
- **Concentraba el mayor riesgo** (el socket de Docker equivale a root) y la mayor parte de los controles del modelo
  de amenazas, para un beneficio mínimo en un proyecto local de una persona.
- El plan Free con repositorio privado no ofrece *environments*, ramas protegidas ni atestaciones.

Sustituto: despliegue local con `./run.sh`, sin registro ni runner propio (ADR-005).
