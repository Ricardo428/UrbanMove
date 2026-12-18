# Urban Move

[![CI](https://github.com/Ricardo428/UrbanMove/actions/workflows/ci.yml/badge.svg)](https://github.com/Ricardo428/UrbanMove/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange)
![Spring Boot 3.2](https://img.shields.io/badge/Spring%20Boot-3.2-6DB33F)
![Terraform](https://img.shields.io/badge/IaC-Terraform-7B42BC)
![LocalStack](https://img.shields.io/badge/AWS-LocalStack%20%2F%20Academy-232F3E)

Sistema distribuido de movilidad urbana (bicicletas y patinetes eléctricos). Proyecto final de Computación en la Nube, Grado en Ingeniería Informática, ULPGC.

Los usuarios reservan un vehículo y hacen viajes; el sistema detecta solo las baterías bajas y las zonas con poca oferta, genera órdenes para el personal de mantenimiento y guarda todo lo que ocurre en un Data Lake del que salen los indicadores del dashboard.

<p align="center">
  <a href="docs/capturas/11.4-dashboard-3-despues-mantenimiento.png">
    <img src="docs/capturas/11.4-dashboard-3-despues-mantenimiento.png" alt="Dashboard operativo de UrbanMove" width="760">
  </a>
  <br><sub>Dashboard operativo (<code>/dashboard.html</code>): flota por estado y zona, y órdenes de mantenimiento y recolocación.</sub>
</p>

## Contenido

- [Arquitectura](#arquitectura)
- [Servicios](#servicios)
- [Requisitos](#requisitos)
- [Cómo ejecutar en local](#cómo-ejecutar-en-local)
- [Compilar y probar](#compilar-y-probar)
- [Estructura del repositorio](#estructura-del-repositorio)
- [Documentación](#documentación)
- [Estado del proyecto](#estado-del-proyecto)
- [Contribuidores](#contribuidores)

## Arquitectura

- **Microservicios Spring Boot** (Java 21), cada uno con su propia base de datos PostgreSQL. Se comunican por API REST con JWT y por **eventos**: cada servicio guarda el evento en su outbox y un proceso lo publica en un topic SNS; los consumidores lo reciben desde su cola SQS (con dead-letter queue) de forma idempotente.
- **Lambdas en Java** para lo que es periódico o reactivo: expiración de reservas, detección de baterías bajas, detección de zonas con déficit, y las tres etapas del Data Lake (ingesta, refinado y data marts).
- **Data Lake en S3** con tres capas: `raw/` (cada evento tal cual llega), `trusted/` (validado y sin duplicados) y `curated/` (hechos listos para agregar). De `curated/` salen **cinco data marts** (demanda, viajes, reservas, mantenimiento y operaciones) que guarda y consulta el servicio Analytics ([ADR-013](docs/adr-013-capas-data-lake-y-data-marts.md)).
- **Infraestructura con Terraform**, la misma para LocalStack y para AWS Academy.
- **Gateway nginx** que sirve la web de usuarios y reenvía `/api/v1/<servicio>` a cada microservicio.

### Vista de contenedores

<p align="center">
  <a href="docs/diagramas/contenedores-mejorado.png">
    <img src="docs/diagramas/contenedores-mejorado.png" alt="Vista de contenedores: clientes, gateway, microservicios, bus de eventos, Lambdas, Data Lake y data marts" width="620">
  </a>
  <br><sub>De arriba abajo: clientes y gateway, microservicios con su PostgreSQL, bus de eventos (SNS y colas SQS), Lambdas y Data Lake con sus data marts. Pulsa la imagen para verla en grande.</sub>
</p>

Hay más diagramas (contexto, componentes de Reservations y Rides y cuatro secuencias) en [docs/diagramas](docs/diagramas/README.md).

### Cómo viaja un evento

Un servicio nunca publica directamente: escribe el evento en su *outbox*, en la misma transacción que el cambio de estado, y un relevo lo envía después. Así no se pierde ningún evento si el bus falla, y si un consumidor falla tres veces el mensaje acaba en su DLQ ([ADR-005](docs/adr-005-outbox-consumidores.md)).

```mermaid
flowchart LR
    S["Servicio<br/>(p. ej. Rides)"] -->|"misma transacción"| O[("Outbox<br/>PostgreSQL")]
    O -->|"OutboxRelay"| T(["SNS<br/>urbanmove-events"])
    T --> Q1["SQS availability"]
    T --> Q2["SQS history"]
    T --> Q3["SQS maintenance-orders"]
    T --> Q4["SQS data lake"]
    Q1 --> C1["Availability<br/>(processed_events)"]
    Q2 --> C2["History<br/>(processed_events)"]
    Q3 --> C3["Maintenance Orders<br/>(processed_events)"]
    Q4 --> L["Lambda ingestion"]
    Q1 -.->|"3 fallos"| D["DLQ propia<br/>(una por cola)"]
```

### Del evento al data mart

```mermaid
flowchart LR
    E["Evento<br/>(cola del lago)"] --> I["Lambda<br/>ingestion"]
    I --> R[("raw/<br/>tal cual llega")]
    R --> F["Lambda<br/>refinement<br/>(cada minuto)"]
    F --> TR[("trusted/<br/>validado, sin duplicados")]
    F --> CU[("curated/<br/>hechos")]
    CU --> M["Lambda<br/>marts<br/>(cada minuto)"]
    M -->|"API con token de servicio"| A["Analytics<br/>5 data marts<br/>(analytics_db)"]
    A --> D["Dashboard<br/>operativo"]
```

## Servicios

| Servicio | Puerto | Qué hace | Contrato |
| --- | --- | --- | --- |
| identity | 8081 | Registro, login y roles | [api-identity](docs/apis/api-identity.md) |
| inventory | 8082 | Alta y estado de los vehículos | [api-inventory](docs/apis/api-inventory.md) |
| availability | 8083 | Recursos disponibles por zona | [api-availability](docs/apis/api-availability.md) |
| reservations | 8084 | Reservas atómicas y expiración | [api-reservations](docs/apis/api-reservations.md) |
| zones | 8085 | Zonas de la ciudad | [api-zones](docs/apis/api-zones.md) |
| profiles | 8086 | Perfil del usuario y baja | [api-profiles](docs/apis/api-profiles.md) |
| rides | 8087 | Viajes (inicio, fin y coste) | [api-rides](docs/apis/api-rides.md) |
| history | 8088 | Historial de eventos por usuario y recurso | [api-history](docs/apis/api-history.md) |
| analytics | 8090 | Data marts, instantánea del sistema (`/overview`) y salud (`/system-health`) | [api-analytics](docs/apis/api-analytics.md) |
| relocation-orders | 8091 | Órdenes de recolocación | [api-relocation-orders](docs/apis/api-relocation-orders.md) |
| maintenance-orders | 8092 | Órdenes de mantenimiento | [api-maintenance-orders](docs/apis/api-maintenance-orders.md) |
| web (gateway) | 8080 | App de usuarios y proxy de `/api/v1/...` | |

El gateway reenvía las rutas `/api/v1/<servicio>` de los 11 servicios (puerto 8080); los puertos propios solo hacen falta para depurar.

## Requisitos

- Docker con Docker Compose
- Java 21 (Maven no hace falta: lo descarga el Maven Wrapper, ver [Compilar y probar](#compilar-y-probar))
- Terraform, para crear el bus de eventos y el Data Lake en LocalStack
- Bash para los scripts (en Windows, Git Bash)

## Cómo ejecutar en local

1. Copia `.env.example` a `.env`. Los valores por defecto sirven para desarrollo local.

   ```bash
   cp .env.example .env
   ```

2. Levanta la infraestructura (PostgreSQL y LocalStack):

   ```bash
   docker compose up -d
   ```

3. Crea el bus de eventos y el Data Lake en LocalStack con Terraform (hace falta tener Terraform instalado):

   ```bash
   cd infra/terraform
   terraform init
   terraform apply -var-file=localstack.tfvars
   cd ../..
   ```

   PostgreSQL crea una base de datos por microservicio al arrancar (`infra/postgres-init.sql`). El topic, las colas con su dead-letter queue y el bucket los crea Terraform (ver [infra/terraform/README.md](infra/terraform/README.md), que explica también cómo usarlo en AWS Academy).

4. Comprueba que todo está listo:

   ```bash
   docker compose ps
   terraform -chdir=infra/terraform output
   docker exec urbanmove-localstack awslocal sqs list-queues
   ```

5. Opcional: levanta también los microservicios y la web (perfil `apps`; los puertos están en la tabla de arriba):

   ```bash
   docker compose --profile apps up -d --build
   curl http://localhost:8081/actuator/health   # identity; igual con 8082 a 8088 y 8090 a 8092
   ```

   - **Variables del `.env`:**
     - Identity necesita `JWT_SECRET` (al menos 32 caracteres), que ya trae un valor de desarrollo en `.env.example`.
     - Si defines `BOOTSTRAP_ADMIN_EMAIL` y `BOOTSTRAP_ADMIN_PASSWORD`, identity crea ese usuario ADMIN al arrancar. Con él se dan de alta los usuarios de mantenimiento y otros administradores.
   - **Web de usuarios y datos de prueba:**
     - La web queda en http://localhost:8080.
     - Para tener zonas y vehículos de prueba, ejecuta `apps/web/seed.sh` (usa el ADMIN del `.env`).
   - **Dashboard operativo:**
     - Está en http://localhost:8080/dashboard.html y se entra con ese mismo ADMIN.
     - Qué muestra cada panel y de dónde sale cada dato está en [docs/dashboard.md](docs/dashboard.md).
   - **App de mantenimiento:**
     - Está en http://localhost:8080/maintenance.html y se entra con una cuenta `MAINTENANCE`.
     - Solo un ADMIN puede crear esas cuentas (`POST /api/v1/identity/users`). Si defines `DEMO_MAINTENANCE_EMAIL` y `DEMO_MAINTENANCE_PASSWORD` en el `.env`, `seed.sh` crea ese operario.
     - Desde la app se retiran, se recargan o reparan y se devuelven al servicio los recursos de las órdenes de mantenimiento, y se recogen y entregan los de las órdenes de recolocación.
   - **Prueba rápida del flujo de identity:**

     ```bash
     curl -X POST http://localhost:8081/api/v1/identity/register \
       -H 'Content-Type: application/json' \
       -d '{"email":"usuario@example.com","password":"Contrasena123"}'
     curl -X POST http://localhost:8081/api/v1/identity/login \
       -H 'Content-Type: application/json' \
       -d '{"email":"usuario@example.com","password":"Contrasena123"}'
     ```

6. Opcional: despliega las Lambdas. Ninguna se crea por defecto: cada una necesita su jar (`./mvnw package -pl lambdas/<módulo> -am -DskipTests`) y su variable de Terraform. Las que firman un token de servicio necesitan además `jwt_secret` (el mismo `JWT_SECRET` del `.env`, por variable de entorno, nunca en un fichero).

   | Lambda | Cuándo se ejecuta | Qué hace | Variable de Terraform |
   | --- | --- | --- | --- |
   | `expiration` | cada minuto | Caduca las reservas vencidas llamando a reservations ([ADR-007](docs/adr-007-lambda-expiracion.md)) | `deploy_expiration_lambda` |
   | `ingestion` | por cada evento de la cola del lago | Lo copia a `raw/` ([ADR-010](docs/adr-010-ingesta-data-lake.md)) | `deploy_ingest_lambda` |
   | `detection` | por cada `RideFinished` | Publica `VehicleBatteryLow` si la batería queda baja ([ADR-011](docs/adr-011-lambda-deteccion-mantenimiento.md)) | `deploy_detection_lambda` |
   | `refinement` | cada minuto | Valida `raw/` hacia `trusted/` y construye `curated/` ([ADR-013](docs/adr-013-capas-data-lake-y-data-marts.md)) | `deploy_refinement_lambda` |
   | `marts` | cada minuto | Sustituye la ventana reciente de cada data mart en Analytics ([ADR-013](docs/adr-013-capas-data-lake-y-data-marts.md)) | `deploy_marts_lambda` |
   | `relocation` | cada 5 minutos | Detecta zonas con déficit y publica `DemandHotspotDetected` ([ADR-012](docs/adr-012-lambda-recolocacion.md)) | `deploy_relocation_lambda` |

   Cada una se explica, con su comando de despliegue y cómo comprobarla, en [infra/terraform/README.md](infra/terraform/README.md). El camino del dato completo, de un evento a un data mart, es `ingestion` → `refinement` → `marts`, y los tres necesitan estar desplegados y analytics levantado.

Para empezar de cero, incluidas las bases de datos, usa `docker compose down -v`. El script de PostgreSQL solo se ejecuta cuando se crea el volumen. Tras un `down -v`, borra también `infra/terraform/terraform.tfstate` y vuelve a ejecutar `terraform apply`, porque LocalStack habrá perdido los recursos.

LocalStack está fijado en la versión 4.12.0. Las versiones más recientes exigen una cuenta y un token (`LOCALSTACK_AUTH_TOKEN`).

## Compilar y probar

No hace falta instalar Maven: el Maven Wrapper (`mvnw`) descarga la primera vez la versión fijada en `.mvn/wrapper/maven-wrapper.properties`. Se necesita Java 21 (el mismo que el CI).

```bash
./mvnw verify                               # todos los módulos (Git Bash, Linux o macOS)
./mvnw -pl services/identity -am verify     # un solo servicio y lo que necesita
mvnw.cmd verify                             # lo mismo en PowerShell o CMD
```

Las pruebas de los servicios con base de datos (como Analytics) usan Testcontainers, así que necesitan Docker Desktop abierto (también en el CI). Para arrancar un servicio fuera de Docker, exporta antes `URBANMOVE_JWT_SECRET` con la misma clave del `.env`.

Con el sistema levantado (paso 5), `apps/web/smoke-test.sh` comprueba las rutas del gateway y `apps/web/e2e-flow.sh` recorre el flujo de usuario completo (registro, reserva, viaje y fin) mostrando los eventos que genera detrás. Ambos aceptan la URL base como argumento (por defecto http://localhost:8080).

Los dos fallos simulados se ejecutan con `scripts/fallo-historial-caido.sh` y `scripts/fallo-marts-analytics-caido.sh`; cada uno para un contenedor, comprueba que el sistema aguanta y lo vuelve a arrancar. Qué demuestran y cómo explicarlos está en [docs/fallos-simulados.md](docs/fallos-simulados.md).

El CI (`.github/workflows/ci.yml`) se ejecuta en cada push y pull request a main, con siete trabajos:

| Trabajo | Qué hace | Evidencia que deja |
| :--- | :--- | :--- |
| `build` | `./mvnw verify`: compila y pasa las pruebas de todos los módulos | Informes de pruebas y los jars de las seis Lambdas, como artefactos de la ejecución |
| `docker` | Construye la imagen de los 11 servicios y del gateway (no se publican: no hay registro ni credenciales) y valida la configuración de nginx con `nginx -t` | Tamaño y capas de cada imagen en el resumen de la ejecución |
| `scripts` | `bash -n` y ShellCheck sobre todos los `.sh` | Salida del trabajo |
| `openapi` | Valida los 11 contratos de `docs/openapi` y comprueba que cada uno tiene tantas operaciones como métodos de controlador | Salida del trabajo |
| `java-estatico` | Checkstyle (`config/checkstyle.xml`, reglas de imports, bloques vacíos, `equals`/`hashCode`, nombres y otros errores típicos) sobre todo el código Java | Salida del trabajo |
| `asyncapi` | Valida el contrato de eventos de `docs/asyncapi` y comprueba que están los 14 eventos de `EventType` | Salida del trabajo |
| `terraform` | `fmt -check`, `init` y `validate` | Salida del trabajo |

Para repetir en local lo que hacen `scripts` y `docker`: `git ls-files '*.sh' | xargs shellcheck -x -S warning` y `docker build -f services/<servicio>/Dockerfile -t urbanmove-<servicio> .`.

## Estructura del repositorio

| Carpeta | Contenido |
| --- | --- |
| `services/` | Un módulo Maven por microservicio (11), cada uno con su propia base de datos |
| `lambdas/` | Funciones Lambda (una por módulo): expiration, ingestion, detection, refinement, marts y relocation |
| `libs/common/` | Código compartido por los servicios: validación del JWT, formato de error y `X-Correlation-Id` |
| `libs/events-contract/` | Sobre y payloads de los eventos, compartidos por servicios y Lambdas |
| `libs/messaging/` | Outbox, publicación en SNS y consumo idempotente desde SQS para los servicios |
| `apps/` | `web/`: gateway nginx, app de usuarios (`index.html`), app de mantenimiento (`maintenance.html`), dashboard operativo (`dashboard.html`) y scripts de datos de prueba, de humo y del flujo de usuario |
| `scripts/` | Los dos fallos simulados de la demo (historial caído y marts con Analytics caído), `rastrear.sh` (sigue un flujo por su correlationId), `metricas.sh` (eventos enviados y consumidos, colas, flota y marts), `reprocesar-dlq.sh` (devuelve los mensajes de una DLQ a su cola) y sus funciones comunes |
| `infra/` | Script de inicialización de PostgreSQL y terraform/ con la infraestructura de AWS (SNS, SQS, S3, Lambdas y EventBridge) |
| `docs/` | Arquitectura, contratos de API y de eventos, estados y ADR |

## Documentación

### Entrega

- [Informe final (PDF)](docs/UrbanMove_Informe_final.pdf)
- [Memoria del proyecto (PDF)](docs/UrbanMove_Memoria.pdf)
- [Flujos obligatorios: cómo reproducir los cinco flujos de demostración (PDF)](docs/flujos-obligatorios.pdf)

### Guías

- [Diagramas de arquitectura](docs/diagramas/README.md)
- [Máquina de estados del recurso](docs/states.md)
- [Propiedad de los datos](docs/data-ownership.md)
- [Tolerancia a fallos y fallos simulados](docs/fallos-simulados.md)
- [Observabilidad](docs/observabilidad.md)
- [Dashboard operativo: paneles y fuentes de cada indicador](docs/dashboard.md)
- [Prueba de carga con Locust](docs/prueba-de-carga.md)

### Contratos

- [Contratos de API](docs/apis/)
- [Contratos OpenAPI de los 11 servicios](docs/openapi/README.md)
- [Contratos de eventos](docs/events.md)
- [Contrato AsyncAPI de los 14 eventos](docs/asyncapi/urbanmove-events.yaml)

### Decisiones de arquitectura (ADR)

- [ADR-001: stack tecnológico](docs/adr-001-stack.md)
- [ADR-002: reservas atómicas](docs/adr-002-reservations.md)
- [ADR-003: Terraform para la infraestructura](docs/adr-003-terraform.md)
- [ADR-004: módulo común, JWT y pruebas con Testcontainers](docs/adr-004-modulo-comun-jwt-pruebas.md)
- [ADR-005: outbox transaccional y consumidores idempotentes](docs/adr-005-outbox-consumidores.md)
- [ADR-006: token de servicio para las llamadas internas](docs/adr-006-token-de-servicio.md)
- [ADR-007: expiración de reservas con una Lambda programada](docs/adr-007-lambda-expiracion.md)
- [ADR-008: despliegue en local con Docker Compose y LocalStack](docs/adr-008-despliegue-local.md)
- [ADR-009: baja de usuario entre Profiles e Identity](docs/adr-009-baja-de-usuario.md)
- [ADR-010: ingesta de eventos al Data Lake con una Lambda sobre SQS](docs/adr-010-ingesta-data-lake.md)
- [ADR-011: Lambda de detección de mantenimiento](docs/adr-011-lambda-deteccion-mantenimiento.md)
- [ADR-012: Lambda de detección de zonas con déficit](docs/adr-012-lambda-recolocacion.md)
- [ADR-013: capas del Data Lake y data marts](docs/adr-013-capas-data-lake-y-data-marts.md)

## Estado del proyecto

Hecho:

- Los 11 servicios y las 6 Lambdas.
- El Data Lake con sus tres capas y los cinco data marts con sus consultas en Analytics, más `/overview` y `/system-health`.
- El gateway con las rutas de todos los servicios, la app de usuarios, la app de mantenimiento y el dashboard operativo.
- Los contratos OpenAPI de los 11 servicios y el AsyncAPI de los 14 eventos.
- El CI: pruebas, imágenes Docker, ShellCheck, Checkstyle, OpenAPI, AsyncAPI y Terraform.
- Tolerancia a fallos: dos fallos simulados con su script, reinicio automático y healthcheck de los servicios en el Compose, y reproceso de dead-letter queues (`scripts/reprocesar-dlq.sh`).
- La prueba de carga con Locust (`scripts/carga.sh`).

El informe final y la memoria están en [Documentación](#entrega).

## Contribuidores

| Nombre | GitHub |
| :--- | :--- |
| Ricardo García Rodríguez | [Ricardo428](https://github.com/Ricardo428) |
| Juan Daniel López Melainine | [0nick3r](https://github.com/0nick3r) |
