# Contratos OpenAPI

Un fichero OpenAPI 3.0.3 por servicio, con todas sus rutas, cuerpos, parámetros, roles necesarios y errores. Son la versión formal de los contratos en lenguaje natural de [`docs/apis`](../apis): los `.md` explican el porqué de cada decisión y estos ficheros permiten generar clientes, probar con Postman o revisar el contrato con una herramienta.

| Fichero | Servicio | Operaciones |
|---|---|---|
| [identity.yaml](identity.yaml) | Identity | 4 |
| [inventory.yaml](inventory.yaml) | Inventory | 3 |
| [availability.yaml](availability.yaml) | Availability | 6 |
| [reservations.yaml](reservations.yaml) | Reservations | 6 |
| [zones.yaml](zones.yaml) | Zones | 4 |
| [profiles.yaml](profiles.yaml) | Profiles | 3 |
| [rides.yaml](rides.yaml) | Rides | 3 |
| [history.yaml](history.yaml) | History | 2 |
| [analytics.yaml](analytics.yaml) | Analytics | 10 |
| [relocation-orders.yaml](relocation-orders.yaml) | Relocation Orders | 6 |
| [maintenance-orders.yaml](maintenance-orders.yaml) | Maintenance Orders | 6 |

El número de operaciones coincide con el de métodos `@GetMapping`, `@PostMapping`, `@PutMapping`… de los controladores de cada servicio.

## Qué tienen en común

- Todos apuntan al gateway (`http://localhost:8080`), no al puerto de cada servicio.
- Seguridad `bearerAuth` (JWT de `POST /api/v1/identity/login`); las rutas públicas llevan `security: []`.
- Todas las operaciones aceptan la cabecera opcional `X-Correlation-Id`.
- Los errores usan el esquema `Error` (`error`, `message`, `correlationId`), igual en todos los servicios.
- Cada fichero es autónomo (no hay referencias entre ficheros), así que se puede abrir o importar por separado.

## Cómo verlos

- **Swagger Editor** (<https://editor.swagger.io>): pegar el contenido del fichero.
- **Postman / Insomnia**: *Import* y elegir el fichero; la colección sale con los ejemplos.
- **En local con Docker**, por ejemplo con Swagger UI:

  ```bash
  docker run --rm -p 8099:8080 -e SWAGGER_JSON=/spec/reservations.yaml \
    -v "$PWD/docs/openapi:/spec" swaggerapi/swagger-ui
  ```

  y abrir <http://localhost:8099>. «Try it out» contra el gateway necesita el servicio levantado y CORS, que el gateway no configura: para probar peticiones es más cómodo Postman.

## Cómo validarlos

```bash
pip install openapi-spec-validator pyyaml
for f in docs/openapi/*.yaml; do python -m openapi_spec_validator "$f"; done
```

La CI ejecuta esto mismo en el job `openapi`, además de comprobar que cada fichero tiene tantas operaciones como métodos de controlador tiene su servicio.

## Cómo se mantienen

Se escribieron a partir de los contratos de `docs/apis` y se contrastaron con los controladores (rutas, métodos, roles, parámetros y validaciones). No se generan en tiempo de ejecución: si cambia un endpoint hay que actualizar a mano el `.md` y el `.yaml`. Si se añade o quita una ruta sin tocar el `.yaml`, el job `openapi` de la CI falla porque el número de operaciones deja de coincidir.
