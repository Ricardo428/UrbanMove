# Prueba de carga con Locust

Extra valorable del enunciado (sección 15). Sirve para comprobar con números dos cosas que el informe afirma en la sección de escalabilidad: que la reserva atómica sigue siendo correcta cuando muchos usuarios compiten por los mismos vehículos (ADR-002) y que el sistema no se degrada de forma descontrolada al subir la carga.

El código está en [`scripts/load/locustfile.py`](../scripts/load/locustfile.py). Ataca el gateway (`web`), como lo haría la web, y no toca nada por fuera de la API.

## Qué simula

| Usuario | Peso | Qué hace |
| :--- | :--- | :--- |
| `RiderUser` | 10 | Se registra y entra una sola vez (el hash BCrypt es lo más caro) y repite, con 1 a 3 s entre acciones: consultar vehículos libres (5), viaje completo (3), reservar y cancelar (1) y carrera por el mismo vehículo (1) |
| `AdminUser` | 1 | El dashboard: `/analytics/overview`, `/demand`, `/system-health` y `/marts` cada 3 a 6 s |

- **Viaje completo:** consulta los vehículos de una zona → reserva uno → confirma → inicia el viaje → espera de 0,5 a 2 s → lo finaliza en la otra zona. Es la ruta que cruza Reservations, Availability, Rides, Zones y los eventos que generan.
- **Carrera:** todos los usuarios que llegan a esa tarea piden el mismo vehículo (el primero de `zone-centro` por identificador). Solo uno puede ganar; el resto debe recibir `409`. Cancela la reserva ganadora para que la siguiente ronda tenga vehículo.
- Solo se usan `zone-centro` y `zone-norte`: `zone-sur` no permite aparcar y daría `422` al finalizar.
- Cada petición lleva `X-Correlation-Id: load-<usuario>-<n>`, así que un fallo concreto se puede seguir con `scripts/rastrear.sh <id>`.

Antes de empezar, la prueba crea con el `ADMIN` del `.env` los vehículos `LOAD-0001…` (`LOAD_VEHICLES`, 40 por defecto, repartidos entre ambas zonas) y espera a que lleguen a Availability. Si ya existen de otra ejecución, los reutiliza. Si no consigue prepararlos, aborta con código de salida 1 en lugar de medir un sistema sin vehículos.

## Qué cuenta como fallo

- **No es fallo:** un `409` al reservar un vehículo que otro acaba de coger. Es el comportamiento correcto de la reserva atómica y se cuenta aparte en el resumen.
- **Es fallo:** cualquier `5xx`, un código inesperado (por ejemplo, un `404` al reservar un vehículo que existe) o un timeout.
- La ejecución termina con código distinto de 0 si fallan más del `LOAD_MAX_FAIL_RATIO` (1 % por defecto) de las peticiones, o si el percentil 95 supera `LOAD_MAX_P95_MS` (sin límite por defecto).

Al terminar imprime un resumen con los viajes completados, las reservas creadas y rechazadas, y cuántas reservas ganaron y perdieron la carrera.

## Cómo ejecutarla

Con el sistema levantado como en la demo (`docker compose --profile apps up -d --build`, `terraform apply` y `apps/web/seed.sh`):

```bash
# Con interfaz web de Locust en http://localhost:8089 (se elige el número de usuarios allí)
docker compose --profile load up --build locust

# Sin interfaz: 30 usuarios, 2 minutos, 5 usuarios nuevos por segundo; deja CSV en scripts/load/results/
scripts/carga.sh 30 2m 5
```

`scripts/carga.sh` acepta `[usuarios] [duración] [llegadas por segundo]` y pasa todo por variables de entorno de Locust, porque en Git Bash (Windows) una ruta como argumento de `docker` se convierte en otra.

También se puede ejecutar Locust directamente sin Docker, con `pip install locust requests` y `locust -f scripts/load/locustfile.py --host http://localhost:8080`. Las credenciales del administrador se leen de `BOOTSTRAP_ADMIN_EMAIL` y `BOOTSTRAP_ADMIN_PASSWORD` (entorno o `.env`).

Variables: `LOAD_VEHICLES`, `LOAD_MAX_FAIL_RATIO` y `LOAD_MAX_P95_MS`; el `LOAD_ADMIN_EMAIL` y el `LOAD_ADMIN_PASSWORD` sustituyen al administrador del `.env` si se quiere otro.

## Cómo leer el resultado

- **Peticiones y fallos por ruta** (tabla de Locust): las filas de `reservar` y `rides/start` son las que cruzan más servicios. Si alguna acumula fallos, ahí está el cuello de botella.
- **Percentiles:** conviene mirar el 95 % y el 99 %, no la media: una cola lenta de reservas se nota ahí.
- **Reservas rechazadas (409):** debe subir al aumentar los usuarios, porque hay los mismos vehículos para más gente. Que un vehículo acabe en dos reservas activas a la vez sería un error grave; la carrera está para comprobar que no ocurre.
- **Después de la prueba:** `scripts/metricas.sh` y el dashboard muestran el efecto en los eventos (cola de cada consumidor, DLQ vacías) y `/analytics/system-health` indica si algún servicio ha caído.

## Resultados de la ejecución del equipo

Se rellena con los datos reales de una ejecución sobre el sistema levantado (no hay cifras inventadas en este documento):

| Usuarios | Duración | Peticiones | Fallos | p95 (ms) | Viajes completados | Reservas 409 | DLQ al terminar |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| _por rellenar_ | | | | | | | |

## Límites de la medida

- Todo corre en una sola máquina: los 11 servicios, PostgreSQL, LocalStack y el propio Locust compiten por la misma CPU y memoria, así que los números sirven para comparar configuraciones entre sí, no para predecir el comportamiento en producción.
- Hay una instancia de cada servicio y un único PostgreSQL con 11 bases (ver sección de escalabilidad del informe).
- LocalStack tiene su propio límite de rendimiento en SNS y SQS, por lo que los eventos pueden acumularse antes que las APIs.
- Los usuarios `load-*@urbanmove.test` y los vehículos `LOAD-*` quedan en las bases; se eliminan con `docker compose down -v`.
