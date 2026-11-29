# ADR 013: Capas `trusted/` y `curated/` del Data Lake y data marts en Analytics

**Estado:** propuesta. Es el contrato de la fase 3: el código de `lambdas/refinement`, `lambdas/marts` y `services/analytics` se escribe después. Parte de que `VehicleReserved` y `RideStarted` ya llevan `vehicleType` (nulo en los eventos anteriores).

**Problema:**
La capa `raw/` ([ADR-010](adr-010-ingesta-data-lake.md)) guarda cada evento tal como llegó, uno por fichero. El enunciado pide además `trusted/` y `curated/`, al menos cuatro data marts, un dashboard y una orden de recolocación que salga de los datos de demanda. Hay que decidir quién construye cada capa, dónde viven los marts y de dónde sale cada indicador del dashboard.

**Alternativas consideradas:**
*   *Marts como ficheros en `curated/` que Analytics lee de S3:* no hace falta ninguna API de escritura ni base de datos, pero cada consulta del dashboard lee y agrega ficheros, no hay SQL que enseñar en la defensa y `data-ownership.md` ya reserva una base `analytics_db`.
*   *La Lambda escribe directamente en `analytics_db`:* añade el driver JDBC, usuario y contraseña de la base a la Lambda, y rompe que cada servicio sea el único que toca su base de datos.
*   *La Lambda escribe en Analytics por API (elegida):* Analytics sigue siendo dueño de sus tablas, la Lambda solo necesita su token de servicio (el mismo mecanismo que la Lambda de expiración, [ADR-006](adr-006-token-de-servicio.md)) y la escritura puede ser idempotente por ventanas.
*   *Fleet y órdenes en curso como marts a partir de eventos:* no es posible con los eventos actuales. Availability no publica eventos y nadie avisa cuando un recurso pasa a `CHARGING` o `REPAIRING`, ni cuando una orden pasa a `IN_PROGRESS`. Añadir eventos de cambio de estado costaría cambios en tres servicios.

**Decisión:**
*   **Dos Lambdas en Java, programadas con EventBridge** (cada minuto en local, igual que la de expiración) y también invocables a mano para la demo:
    *   `lambdas/refinement`: `raw/` → `trusted/` → `curated/`.
    *   `lambdas/marts`: `curated/` → marts de `analytics_db`, a través de `PUT /api/v1/analytics/marts/{mart}` ([api-analytics.md](apis/api-analytics.md)).
*   **`trusted/`:** `trusted/event_type=<tipo>/event_date=AAAA-MM-DD/events.jsonl`. Eventos con sobre y `payload` validados contra el record de `libs/events-contract`, con `eventId` sin duplicados, ordenados por `timestamp` y compactados en un fichero por tipo y día (resuelve los muchos ficheros pequeños de raw, ADR-010). Lo que no valida (tipo o versión desconocidos, campo obligatorio que falta) no se descarta: va a `quarantine/event_date=.../` con el motivo, para poder revisarlo.
*   **`curated/`:** hechos con una fila por entidad, listos para agregar: `curated/domain=<dominio>/dt=AAAA-MM-DD/<hecho>.jsonl`, con los dominios `rides`, `reservations`, `demand`, `maintenance` y `operations`. Aquí se unen eventos de la misma entidad (el `RideStarted` con su `RideFinished`; el `VehicleReserved` con su cancelación, expiración o viaje) y se calcula lo que ningún evento trae solo (la zona y el tipo de una reserva cancelada).
*   **Idempotente y recalculable por ventanas:** cada ejecución reconstruye por completo los ficheros de los últimos N días (por defecto 2, para cubrir los viajes que cruzan medianoche). Repetirla da el mismo resultado y recalcular una ventana más ancha no deja nada viejo. La misma idea se aplica a los marts: el `PUT` sustituye las filas de una ventana.
*   **Cinco marts** (`demand`, `rides`, `reservations`, `maintenance`, `operations`), definidos en [api-analytics.md](apis/api-analytics.md), cada uno con una pregunta del enunciado. `demand` se guarda en franjas de 15 minutos para poder responder "la última hora" sin esperar a que cierre la hora.
*   **Estado actual desde el dueño del dato.** Recursos por estado, órdenes por estado y servicios activos no salen de marts: `GET /overview` y `GET /system-health` los piden en el momento, con timeout de 2 s y solo lectura, y degradan bloque a bloque si uno no responde. Es una combinación justificada de fuentes (enunciado, 3.3): los marts dicen *qué pasó*, los dueños dicen *cómo está*.
*   **La regla de recolocación vive en la Lambda de recolocación**, no en Analytics ([ADR-012](adr-012-lambda-recolocacion.md)): lee `GET /api/v1/analytics/demand?windowMinutes=60` y el recuento de recursos disponibles de Availability. Analytics solo responde y devuelve `dataUpTo` (hasta cuándo ha leído el lago la última construcción, aunque no haya eventos nuevos), para que la Lambda no decida con un mart parado.
*   **Ningún microservicio operacional depende de Analytics.** Reservas, viajes y mantenimiento no la llaman: si cae, el dashboard pierde datos y la recolocación se retrasa, pero nada más.

**Consecuencias:**
*   *Positivas:* el lago queda en tres capas con un contrato claro y reproducible; un fallo de una Lambda se arregla volviendo a ejecutarla; Analytics es el único que toca `analytics_db`; el dashboard degrada por bloques; hay SQL que enseñar para cada mart.
*   *Negativas:* los marts van con un retraso de hasta un minuto más lo que tarde el lote (el dashboard muestra `dataAsOf` para que se vea). Reconstruir ventanas completas en cada ejecución no escala a mucho volumen; para esta práctica es aceptable y se mitigaría con particiones por hora y reprocesando solo la última. Analytics tiene una API de escritura que solo `ADMIN` puede llamar.
*   *Limitaciones:* no hay mart de flota ni de usuarios (el enunciado exige cuatro de siete). Los eventos anteriores a `vehicleType` se guardan con tipo `UNKNOWN` y la consulta de ventana los omite. Las órdenes de recolocación en curso y las de mantenimiento en curso solo se ven en `/overview`, no en el histórico.
*   *Pendiente:* confirmar con el profesor que las Lambdas pueden ser en Java (ADR-007) y que S3 en LocalStack vale como Data Lake.
