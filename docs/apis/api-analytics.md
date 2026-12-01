**Estado:** propuesta. El endpoint de demanda (sección 1) lo necesita la Lambda de recolocación y su contrato ya está acordado; el resto son las consultas del dashboard y la escritura de los marts ([ADR-013](../adr-013-capas-data-lake-y-data-marts.md)).

Consultas agregadas para el dashboard operativo y para la Lambda de recolocación. Tiene dos fuentes distintas, y cada endpoint dice de cuál bebe:

*   **Data marts** (`analytics_db`): tablas agregadas que construye la Lambda de data marts a partir de la capa `curated/` del Data Lake. Responden a *tendencias* (qué pasó por franja, zona y tipo de recurso) y se actualizan con la última ejecución de la Lambda, no en tiempo real.
*   **Instantánea en vivo** (secciones 7 y 8): Analytics pregunta ahora mismo a los servicios dueños del dato, con un timeout corto y de solo lectura. Responden a *cómo está el sistema ahora* (recursos por estado, órdenes por estado, servicios activos).

Analytics **no recibe ni emite eventos**, y ninguna operación de reservas, viajes o mantenimiento depende de él: si cae, el resto sigue funcionando. Las tablas de los marts las escribe solo Analytics: la Lambda de data marts le envía cada ventana ya calculada (sección 10) y no tiene credenciales de la base ([data-ownership.md](../data-ownership.md)). Todas las peticiones llevan `Authorization: Bearer <token_jwt>` y requieren rol `ADMIN`: el dashboard entra como `ADMIN`, y las Lambdas de recolocación y de data marts con su token de servicio ([adr-006-token-de-servicio.md](../adr-006-token-de-servicio.md)).

**Puerto:** 8090. En Docker Compose el servicio se llama `analytics`, así que desde la red `urbanmove-net` se llega con `http://analytics:8090`.

**Formato de error:**
```json
{
  "error": "BAD_REQUEST",
  "message": "windowMinutes debe estar entre 15 y 180",
  "correlationId": "c-5d02aa31"
}
```

**Parámetros comunes de las consultas de marts:**

| Parámetro | Por defecto | Significado |
| :--- | :--- | :--- |
| `from`, `to` | Últimas 24 h | Intervalo `[from, to)` en ISO 8601 (UTC). |
| `zoneId` | todas | Filtra por zona. |
| `vehicleType` | todos | `BIKE` o `SCOOTER`. |
| `granularity` | según el endpoint | Cómo se agrupan las filas en el tiempo: `15m`, `hour` o `day`. Solo se puede pedir una granularidad igual o más gruesa que la del mart. |

Todas devuelven dos marcas de tiempo de `mart_refresh` (ver más abajo): `dataAsOf`, cuándo se actualizó el mart por última vez (lo que el dashboard muestra como "datos de las 16:04"), y `dataUpTo`, el instante hasta el que la última construcción ha leído el Data Lake (sección 1: avanza en cada construcción aunque no haya eventos nuevos). Quien decide con estos datos (la Lambda de recolocación) compara `dataUpTo` con la hora actual para saber si están al día. Si el mart nunca se ha actualizado, las dos son `null` y las listas salen vacías.

Errores comunes de las consultas: `400 Bad Request` (fecha mal formada, `from` no anterior a `to`, `granularity` no permitida, `vehicleType` desconocido, intervalo de más de 31 días), `401 Unauthorized` (sin token o no válido) y `403 Forbidden` (el token no es de `ADMIN`).

## 1. Demanda por zona y tipo de vehículo
**Endpoint:** `GET /api/v1/analytics/demand?windowMinutes=60` (rol `ADMIN`) \
**Descripción:** Devuelve cuántas peticiones de vehículo ha tenido cada zona, por tipo, en la ventana más reciente. Lo consulta la Lambda de recolocación (token de servicio `svc-relocation`, rol `ADMIN`) para aplicar la regla de la sección 8.3 del enunciado. También puede usarlo el dashboard. Sale del data mart de demanda.

`windowMinutes` es opcional (por defecto 60, entre 15 y 180). Se redondea hacia arriba a un múltiplo de 15, porque `mart_demand` guarda franjas de 15 minutos.

**Qué cuenta como petición:**
*   Cada `VehicleReserved` de la zona (`zoneId`).
*   Cada `RideStarted` **sin reserva** (`reservationId` = `null`) de la zona de origen (`originZoneId`).

Un viaje que empieza desde una reserva no se cuenta, porque esa reserva ya se contó en `VehicleReserved`: si se sumaran los dos, un mismo usuario contaría dos veces. Las reservas rechazadas (vehículo ya reservado) no emiten evento, así que no se cuentan.

**La ventana la decide analytics.** `windowEnd` es el final de la franja de 15 minutos en curso y `windowStart` es `windowEnd` menos `windowMinutes` (ya redondeado), así que los dos caen en un límite de franja y pueden diferir de la hora actual hasta 15 minutos. La respuesta dice siempre la ventana usada (`windowStart`, `windowEnd`), y la Lambda la copia tal cual en `DemandHotspotDetected`.

**Respuesta Exitosa (200 OK):**
```json
{
  "windowStart": "2026-10-13T15:00:00Z",
  "windowEnd": "2026-10-13T16:00:00Z",
  "dataUpTo": "2026-10-13T15:58:40Z",
  "zones": [
    {
      "zoneId": "zone-centro",
      "vehicleType": "SCOOTER",
      "reservations": 11,
      "ridesWithoutReservation": 3,
      "requests": 14
    },
    {
      "zoneId": "zone-norte",
      "vehicleType": "BIKE",
      "reservations": 2,
      "ridesWithoutReservation": 0,
      "requests": 2
    }
  ]
}
```
*   `requests` = `reservations` + `ridesWithoutReservation`. Es el valor que compara la Lambda y el que va en `requestsLastHour`.
*   `dataUpTo` es el momento hasta el que el data mart está procesado: contiene todos los eventos anteriores. Lo actualiza quien construye el data mart **en cada construcción, aunque no haya encontrado eventos nuevos**. Como el data mart se construye cada cierto tiempo, puede ir unos minutos por detrás. Si es `null`, el data mart no se ha construido nunca.
*   **Por qué no es el `timestamp` del último evento:** de madrugada puede pasar una hora sin reservas ni viajes. Con esa definición, `dataUpTo` dejaría de avanzar y la Lambda no podría distinguir un data mart parado de una ciudad sin demanda. Así, un `dataUpTo` reciente con pocas peticiones es poca demanda de verdad, y un `dataUpTo` viejo es que el data mart ha dejado de construirse.
*   Solo aparecen las combinaciones de zona y tipo con al menos una petición. Si no hay ninguna, `"zones": []`.
*   No incluye los vehículos disponibles: el recuento actual lo da Availability (`GET /api/v1/availability?type=`), y la Lambda lo pide allí.

**Errores:**

| Código | Cuándo |
| :--- | :--- |
| `400 Bad Request` | `windowMinutes` no es un número entre 15 y 180. |
| `401 Unauthorized` | Falta el token o no es válido. |
| `403 Forbidden` | El token no es de `ADMIN`. |

**Evento emitido:** ninguno.

**Requisito en los eventos:** para contar por tipo, `VehicleReserved` y `RideStarted` llevarán un campo nuevo, `vehicleType` (`BIKE` o `SCOOTER`). Es un cambio compatible ([events.md](../events.md), regla de evolución). Los eventos anteriores al cambio llegan con `vehicleType` `null`: el data mart los guarda con tipo `UNKNOWN` (salen en la serie de la sección 2) y esta consulta los omite, porque la regla de recolocación necesita el tipo.

## 2. Serie de demanda
**Endpoint:** `GET /api/v1/analytics/demand/series` (fuente: `mart_demand`; `granularity` `15m`, `hour` por defecto, o `day`) \
**Descripción:** Las mismas peticiones de la sección 1, pero como serie por franja, zona y tipo, para el gráfico de demanda por franja horaria del dashboard. Acepta los parámetros comunes. Incluye las peticiones de tipo `UNKNOWN`.

**Respuesta Exitosa (200 OK):**
```json
{
  "dataAsOf": "2026-10-13T16:04:12Z",
  "dataUpTo": "2026-10-13T16:03:41Z",
  "granularity": "hour",
  "rows": [
    { "bucketStart": "2026-10-13T15:00:00Z", "zoneId": "zone-centro", "vehicleType": "SCOOTER", "reservations": 8, "ridesWithoutReservation": 6, "requests": 14 }
  ]
}
```

**Evento emitido:** ninguno.

## 3. Viajes
**Endpoint:** `GET /api/v1/analytics/rides` (fuente: `mart_rides`; granularidad por defecto `hour`, mínima `hour`) \
**Descripción:** Viajes terminados por hora de fin, zona de origen y de destino y tipo, con duración y coste. Responde a "orígenes y destinos más frecuentes" y "duración media". Acepta los parámetros comunes, con estas particularidades: `zoneId` filtra por zona de **origen**, `granularity` es `hour` (por defecto) o `day`, y los viajes cuyo inicio no llevaba `vehicleType` salen con tipo `UNKNOWN`. Con `groupBy=route` devuelve, en lugar de franjas, los pares origen-destino ordenados por número de viajes (`limit`, por defecto 10, máximo 50; solo se admite con `groupBy=route`).

**Respuesta Exitosa (200 OK):**
```json
{
  "dataAsOf": "2026-10-13T16:04:12Z",
  "granularity": "hour",
  "rows": [
    { "bucketStart": "2026-10-13T11:00:00Z", "originZoneId": "zone-centro", "destinationZoneId": "zone-norte", "vehicleType": "SCOOTER", "rides": 5, "avgDurationMinutes": 27.4, "totalCost": 21.50 }
  ]
}
```

`avgDurationMinutes` (con un decimal) se calcula al consultar a partir de la suma de duraciones. Con `groupBy=route` la respuesta cambia a `{ "dataAsOf", "dataUpTo", "groupBy": "route", "rows": [ { "originZoneId", "destinationZoneId", "rides", "avgDurationMinutes", "totalCost" } ] }`, sumando todas las horas y tipos del intervalo (si se filtra por `vehicleType`, solo ese tipo).

**Evento emitido:** ninguno.

## 4. Reservas
**Endpoint:** `GET /api/v1/analytics/reservations` (fuente: `mart_reservations`; granularidad por defecto `day`, mínima `day`) \
**Descripción:** Reservas por día de creación, zona y tipo, y cómo terminaron: usadas (con un viaje), canceladas, expiradas o aún sin resolver. Responde a "cuántas reservas caducan" y "en qué zonas se reserva lo que luego no se usa". Acepta los parámetros comunes, con `granularity` solo `day`: un día entra si su comienzo (00:00 UTC) cae en `[from, to)`. Las reservas anteriores a que `VehicleReserved` llevara `vehicleType` salen con tipo `UNKNOWN`. Cada reserva cuenta en el día en que se creó, aunque termine al día siguiente.

**Respuesta Exitosa (200 OK):**
```json
{
  "dataAsOf": "2026-10-13T16:04:12Z",
  "granularity": "day",
  "rows": [
    { "day": "2026-10-13", "zoneId": "zone-centro", "vehicleType": "SCOOTER", "created": 20, "used": 12, "cancelled": 3, "expired": 4, "pending": 1, "expiredRate": 0.2 }
  ]
}
```

`pending = created - used - cancelled - expired` y `expiredRate = expired / created` (0 si `created` es 0, con cuatro decimales como mucho) se calculan al consultar. Una reserva se cuenta como usada si un `RideStarted` trae su `reservationId`; si por error tuviera dos desenlaces, cuenta el más temprano.

**Evento emitido:** ninguno.

## 5. Mantenimiento
**Endpoint:** `GET /api/v1/analytics/maintenance` (fuente: `mart_maintenance`; granularidad por defecto `day`, mínima `day`) \
**Descripción:** Detecciones de batería baja, retiradas y reincorporaciones por día y motivo, y el tiempo medio que pasan los recursos fuera de servicio (de la retirada a la reincorporación). Parámetros opcionales: `from`, `to`, `reason` (`BATTERY_LOW`, `FAULT`, `USAGE` o `UNKNOWN`) y `granularity` (solo `day`). Los filtros `zoneId` y `vehicleType` se ignoran: este mart no los lleva. Un día entra en la respuesta si su comienzo (00:00 UTC) está en `[from, to)`.

**Respuesta Exitosa (200 OK):**
```json
{
  "dataAsOf": "2026-10-13T16:04:12Z",
  "dataUpTo": "2026-10-13T16:03:41Z",
  "granularity": "day",
  "rows": [
    { "day": "2026-10-13", "reason": "BATTERY_LOW", "detected": 6, "withdrawn": 5, "returned": 4, "avgHoursOutOfService": 3.2 }
  ]
}
```

`avgHoursOutOfService` (horas con un decimal) se calcula al consultar y es `null` si ninguna de las reincorporaciones de ese día y motivo tiene la retirada conocida. La reincorporación (`VehicleReturnedToService`) no lleva motivo ni hora de retirada: se une por `orderId` con la retirada (`VehicleWithdrawnForMaintenance`) y se cuenta el día en que ocurre la reincorporación con el motivo de su retirada. Si la retirada no aparece en el lago, el motivo es `UNKNOWN` y no cuenta para la media.

**Evento emitido:** ninguno.

## 6. Operaciones (recolocación)
**Endpoint:** `GET /api/v1/analytics/operations` (fuente: `mart_operations`; granularidad por defecto `day`, mínima `day`) \
**Descripción:** Zonas con demanda no atendida detectadas, órdenes de recolocación creadas y completadas, y el retraso medio entre crear y completar una orden. Responde a "qué órdenes se crean y cuántas se completan, con qué retraso". Parámetros opcionales: `from`, `to`, `zoneId`, `vehicleType` (`BIKE` o `SCOOTER`) y `granularity` (solo `day`). Un día entra en la respuesta si su comienzo (00:00 UTC) está en `[from, to)`.

**Respuesta Exitosa (200 OK):**
```json
{
  "dataAsOf": "2026-10-13T16:04:12Z",
  "dataUpTo": "2026-10-13T16:03:41Z",
  "granularity": "day",
  "rows": [
    { "day": "2026-10-13", "zoneId": "zone-centro", "vehicleType": "SCOOTER", "hotspots": 3, "ordersCreated": 1, "ordersCompleted": 1, "avgDelayMinutes": 90.0 }
  ]
}
```

`zoneId` es la zona destino de la orden (o la del hotspot). Cada hecho cuenta el día de su fecha: el hotspot, el día del evento; la orden creada, el día de `createdAt`, y la completada, el día de `completedAt`. `avgDelayMinutes` (minutos con un decimal) se calcula al consultar y es `null` si ninguna de las órdenes completadas ese día, en esa zona y para ese tipo tiene la creación conocida. `RelocationOrderCompleted` no lleva el tipo de recurso ni cuándo se creó la orden: se unen por `orderId` con `RelocationOrderCreated`, que puede ser de hasta siete días antes. Si esa creación no aparece en el lago, la completada cuenta con tipo `UNKNOWN`, no entra en el retraso medio y no sale al filtrar por `vehicleType`.

**Evento emitido:** ninguno.

## 7. Instantánea del sistema
**Endpoint:** `GET /api/v1/analytics/overview` (fuente: servicios dueños, en vivo) \
**Descripción:** Recursos por estado y zona, y órdenes por estado. Es la parte "ahora mismo" del dashboard. Cada bloque se pide a su dueño, a la vez que los demás, con un timeout de 2 s; si uno no responde, ese bloque sale `null` y su fuente figura como `DOWN`, pero el resto se devuelve igualmente (degradación funcional).

**Respuesta Exitosa (200 OK):**
```json
{
  "generatedAt": "2026-10-13T16:05:00Z",
  "fleet": {
    "total": 40,
    "byStatus": { "AVAILABLE": 24, "RESERVED": 3, "IN_USE": 5, "LOW_BATTERY": 2, "WITHDRAWN": 1, "CHARGING": 3, "REPAIRING": 2, "READY_FOR_SERVICE": 0, "RETIRED": 0 },
    "byZone": [
      { "zoneId": "zone-centro", "AVAILABLE": 2, "RESERVED": 1, "IN_USE": 3, "LOW_BATTERY": 0, "WITHDRAWN": 0, "CHARGING": 0, "REPAIRING": 0, "READY_FOR_SERVICE": 0, "RETIRED": 0 }
    ]
  },
  "maintenanceOrders": { "OPEN": 2, "WITHDRAWN": 1, "IN_PROGRESS": 4, "COMPLETED": 17 },
  "relocationOrders": { "OPEN": 1, "IN_PROGRESS": 0, "COMPLETED": 3, "CANCELLED": 0 },
  "sources": { "availability": "UP", "maintenance-orders": "UP", "relocation-orders": "UP" }
}
```

**Evento emitido:** ninguno.

## 8. Salud del sistema
**Endpoint:** `GET /api/v1/analytics/system-health` (fuente: servicios y colas, en vivo) \
**Descripción:** Qué servicios responden y cuántos mensajes hay en cada dead-letter queue. Es el panel de salud técnica del dashboard. Analytics llama al `/actuator/health` de cada servicio de su lista de configuración (timeout de 2 s) y lee de SQS el número de mensajes de cada cola `*-dlq`.

**Respuesta Exitosa (200 OK):**
```json
{
  "generatedAt": "2026-10-13T16:05:00Z",
  "services": [
    { "name": "reservations", "status": "UP" },
    { "name": "history", "status": "DOWN" }
  ],
  "deadLetterQueues": [
    { "queue": "urbanmove-datalake-ingest-dlq", "messages": 0 },
    { "queue": "urbanmove-history-dlq", "messages": 0 }
  ],
  "failedEvents": 0
}
```

Un servicio está `UP` si su `/actuator/health` responde 2xx con `"status": "UP"`; si no responde a tiempo, responde con otro código o con otro estado, está `DOWN`. La lista de servicios, su puerto, el timeout y el prefijo de las colas están en `urbanmove.analytics.*` (`application.yml`); Analytics no se incluye a sí mismo. Los mensajes de cada cola son los visibles (`ApproximateNumberOfMessages` de SQS).

`failedEvents` es la suma de los mensajes de todas las dead-letter queues. Si no se pueden leer las colas, `deadLetterQueues` sale `null` y `failedEvents` también; los servicios se informan igualmente.

**Evento emitido:** ninguno.

## 9. Estado de los marts
**Endpoint:** `GET /api/v1/analytics/marts` \
**Descripción:** Cuándo se actualizó cada mart por última vez y qué ventana de datos cubrió. Es lo que el dashboard enseña como "datos de las 16:04" y lo que permite ver el antes y después de una actualización en la demo.

**Respuesta Exitosa (200 OK):**
```json
[
  { "mart": "mart_demand", "refreshedAt": "2026-10-13T16:04:12Z", "dataUpTo": "2026-10-13T16:03:41Z", "windowFrom": "2026-10-12T00:00:00Z", "windowTo": "2026-10-13T16:00:00Z", "rowsWritten": 96 }
]
```

**Evento emitido:** ninguno.

## 10. Escribir una ventana de un mart (interno)
**Endpoint:** `PUT /api/v1/analytics/marts/{mart}` (rol `ADMIN`; lo llama la Lambda de data marts con su token de servicio) \
**Descripción:** Sustituye todas las filas del mart dentro de la ventana `[windowFrom, windowTo)` por las que se envían. Se hace en una sola transacción (borrar la ventana e insertar las filas), así que repetir la misma petición deja el mismo resultado y recalcular una ventana más ancha o más estrecha no deja filas viejas. Es lo que permite reintentar una ejecución fallida de la Lambda y recalcular por ventanas temporales.

`{mart}` es uno de `demand`, `rides`, `reservations`, `maintenance`, `operations`.

**Petición:**
```json
{
  "windowFrom": "2026-10-13T15:00:00Z",
  "windowTo": "2026-10-13T16:00:00Z",
  "dataUpTo": "2026-10-13T15:59:40Z",
  "rows": [
    { "bucketStart": "2026-10-13T15:00:00Z", "zoneId": "zone-centro", "vehicleType": "SCOOTER", "reservations": 8, "ridesWithoutReservation": 6 }
  ]
}
```

Cada fila lleva las columnas del mart (las de su consulta sin los campos calculados, como `requests`, `expiredRate` o `avgDurationMinutes`, que se derivan al consultar). `dataUpTo` es el instante en que la Lambda empezó a leer el lago, el límite hasta el que el cálculo cubre eventos (la misma definición de la sección 1: avanza en cada construcción aunque no haya eventos nuevos). Analytics lo guarda en `mart_refresh` y nunca lo hace retroceder (si llega uno anterior, conserva el mayor). Un evento que llegue al lago con retraso entra en la siguiente construcción, que recalcula la ventana. Una petición lleva como mucho 5000 filas. Una lista de filas vacía es válida y deja la ventana sin filas. Están disponibles los cinco marts; cualquier otro nombre responde `400`. Las filas de `rides` llevan `bucketStart` (alineado a la hora), `originZoneId`, `destinationZoneId`, `vehicleType`, `rides`, `totalDurationMinutes` y `totalCost` (como mucho dos decimales). Las de `reservations` llevan `day` (`AAAA-MM-DD`), `zoneId`, `vehicleType`, `created`, `used`, `cancelled` y `expired`; su ventana va de las 00:00 UTC de un día a las 00:00 UTC de otro (si no, `400`) y `used + cancelled + expired` no puede superar `created`. Las de `maintenance` llevan `day`, `reason` (`BATTERY_LOW`, `FAULT`, `USAGE` o `UNKNOWN`), `detected`, `withdrawn`, `returned`, `returnedTimed` (reincorporaciones con la retirada conocida, no mayor que `returned`) y `outOfServiceMinutes` (suma de sus minutos fuera de servicio; 0 si `returnedTimed` es 0); su ventana también va de medianoche a medianoche UTC. Las de `operations` llevan `day`, `zoneId`, `vehicleType` (`BIKE`, `SCOOTER` o `UNKNOWN`), `hotspots`, `ordersCreated`, `ordersCompleted`, `completedTimed` (completadas con la creación conocida, no mayor que `ordersCompleted`) y `delayMinutes` (suma de sus minutos de retraso; 0 si `completedTimed` es 0); su ventana también es de días enteros UTC.

**Respuesta Exitosa (200 OK):**
```json
{ "mart": "demand", "windowFrom": "2026-10-13T15:00:00Z", "windowTo": "2026-10-13T16:00:00Z", "rowsWritten": 1, "refreshedAt": "2026-10-13T16:04:12Z" }
```

**Errores:**

| Código | Cuándo |
| :--- | :--- |
| `400 Bad Request` | `{mart}` desconocido, falta `dataUpTo`, ventana mal formada o con `windowFrom` no anterior a `windowTo`, una fila fuera de la ventana (que es cerrada por la izquierda y abierta por la derecha) o con `bucketStart` que no cae en un límite de franja (15 minutos en `demand`, una hora en `rides`), dos filas con la misma clave, una fila con valores negativos, un tipo que no es `BIKE`, `SCOOTER` o `UNKNOWN` o campos que faltan, o más de 5000 filas. Si algo falla, no se escribe nada y la ventana anterior queda como estaba. |
| `401 Unauthorized` | Falta el token o no es válido. |
| `403 Forbidden` | El token no es de `ADMIN`. |

**Evento emitido:** ninguno.

## Data marts

Viven en `analytics_db`, con migraciones Flyway del propio servicio. Solo Analytics los lee y los escribe; ninguna Lambda toca la base de datos.

| Tabla | Granularidad (clave primaria) | Medidas | Eventos de los que sale |
| :--- | :--- | :--- | :--- |
| `mart_demand` | `bucket_start` (15 min), `zone_id`, `vehicle_type` | `reservations`, `rides_without_reservation` | `VehicleReserved`, `RideStarted` sin `reservationId` |
| `mart_rides` | `bucket_start` (hora), `origin_zone_id`, `destination_zone_id`, `vehicle_type` | `rides`, `total_duration_minutes`, `total_cost` | `RideFinished` |
| `mart_reservations` | `day`, `zone_id`, `vehicle_type` | `created`, `used`, `cancelled`, `expired` | `VehicleReserved`, `RideStarted` con `reservationId`, `ReservationCancelled`, `ReservationExpired` |
| `mart_maintenance` | `day`, `reason` | `detected`, `withdrawn`, `returned`, `returned_timed`, `out_of_service_minutes` | `VehicleBatteryLow`, `VehicleWithdrawnForMaintenance`, `VehicleReturnedToService` |
| `mart_operations` | `day`, `zone_id`, `vehicle_type` | `hotspots`, `orders_created`, `orders_completed`, `completed_timed`, `completed_delay_minutes` | `DemandHotspotDetected`, `RelocationOrderCreated`, `RelocationOrderCompleted` |
| `mart_refresh` | `mart` | `refreshed_at`, `data_up_to`, `window_from`, `window_to`, `rows_written` | (metadatos) |

`VehicleReserved` y `RideStarted` llevan `vehicleType` ([events.md](../events.md)); las demás tablas lo toman de ellos al unir cada evento con el de su misma reserva o viaje en la capa `curated/` ([ADR-013](../adr-013-capas-data-lake-y-data-marts.md)). Los eventos anteriores a ese campo llegan con `vehicleType` `null` y se guardan con tipo `UNKNOWN`.

**Ejemplos de consulta** (los que se enseñan en la defensa):

```sql
-- Zonas con más reservas que caducan
SELECT zone_id, sum(expired)::float / nullif(sum(created), 0) AS expired_rate
FROM mart_reservations GROUP BY zone_id ORDER BY expired_rate DESC;

-- Peticiones de la última hora por zona y tipo (entrada de la regla de recolocación)
SELECT zone_id, vehicle_type, sum(reservations + rides_without_reservation) AS requests
FROM mart_demand WHERE bucket_start >= now() - interval '1 hour'
GROUP BY zone_id, vehicle_type;
```

## Dependencias en otros servicios

Analytics usa tres lecturas pequeñas de los servicios dueños. Son de solo lectura y las llama `/overview`, con su token de servicio:

| Servicio | Endpoint | Devuelve |
| :--- | :--- | :--- |
| Availability | `GET /api/v1/availability/summary` | Número de recursos por estado, en total y por zona. |
| Maintenance Orders | `GET /api/v1/maintenance-orders/summary` | Número de órdenes por estado. |
| Relocation Orders | `GET /api/v1/relocation-orders/summary` | Número de órdenes por estado. |

Los tres devuelven un objeto de contadores y aceptan solo `ADMIN`. Están descritos en los contratos de cada servicio ([availability](api-availability.md), [maintenance-orders](api-maintenance-orders.md) y [relocation-orders](api-relocation-orders.md)).
