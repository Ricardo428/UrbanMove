# Dashboard operativo

**Estado:** implementado (tareas 6a-6f) en `http://localhost:8080/dashboard.html`. Es la tercera interfaz del enunciado (sección 3.3), separada de la app de usuarios y de la app de mantenimiento. Este documento dice qué paneles tiene, de dónde sale cada indicador y por qué, y es lo que se explica en el paso 4 del flujo 11.4 ("qué servicios, eventos y fuentes de datos alimentan cada indicador").

## 1. Dónde vive y quién entra

*   **Una página aparte de la misma web:** `apps/web/public/dashboard.html` con su propio módulo `dashboard.js`, servida por el gateway en `http://localhost:8080/dashboard.html`. La app de usuarios sigue en `/`.
*   **Mismo origen que la API:** todas las llamadas van a `/api/v1/...` en `localhost:8080`, así que no hay CORS. Las rutas de `analytics`, `relocation-orders` y `maintenance-orders` ya están en `nginx.conf`.
*   **Reutiliza las piezas comunes de la web:** `api.js` (token, `X-Correlation-Id` y errores), `session.js` (sesión en `sessionStorage`, por pestaña) y `ui.js` (mostrar resultados). El dashboard solo añade lo suyo.
*   **Solo `ADMIN`:** la página pide login. Si el usuario no es `ADMIN`, lo dice y no carga nada. Quien decide de verdad son los servicios: todos los endpoints del dashboard responden `403` a otro rol. El usuario es el `ADMIN` inicial (`BOOTSTRAP_ADMIN_EMAIL` en `.env`, el mismo de `seed.sh`).

**Por qué una página aparte y no una pestaña dentro de la app de usuarios:** el enunciado pide interfaces diferenciadas con responsabilidades separadas. Cada página carga solo su código y llama a sus endpoints; un cambio en el dashboard no toca la app de usuarios. Compartir `api.js` y `session.js` evita repetir la parte común (cómo se llama a la API y cómo se guarda la sesión).

## 2. Dos tipos de datos, dos ritmos

| | En vivo | Tendencias |
| :--- | :--- | :--- |
| **Pregunta** | ¿Cómo está el sistema ahora? | ¿Qué ha pasado por franja, zona y tipo? |
| **Fuente** | Los servicios dueños, consultados en el momento (`/overview`, `/system-health`, availability) | Los data marts de Analytics, que construye la Lambda de marts desde `curated/` del Data Lake |
| **Frescura** | La del momento de la consulta | La de la última ejecución de la Lambda: se muestra `dataAsOf` ("datos de las 16:04") |
| **Recarga** | Automática cada 10 s y con el botón "Actualizar" | Con el botón "Consultar" y automática cada 60 s (la Lambda de marts se ejecuta cada minuto) |

Cada panel en vivo enseña, junto a cada número, cuánto ha cambiado desde la recarga anterior (por ejemplo, "Reservados 3 (+1)"). Es el "antes y después" del flujo 11.4 sin tener que hacer capturas.

## 3. Paneles e indicadores

Cada fila responde a un punto del mínimo de la sección 3.3 del enunciado.

| Panel | Mínimo del enunciado | Endpoint | Servicio dueño | De dónde sale el dato |
| :--- | :--- | :--- | :--- | :--- |
| **Flota ahora** | Recursos disponibles, reservados, en uso, en carga, en reparación y retirados | `GET /api/v1/analytics/overview` → `fleet` | Availability (vía Analytics) | Estado actual de `vehicle_state`. Lo cambian las APIs de reserva, inicio de viaje y órdenes, y los eventos `VehiclePurchased`, `ReservationCancelled`, `ReservationExpired` y `RideFinished` (que deja el recurso en `LOW_BATTERY` si llega con poca batería). |
| **Flota por zona** | (el mismo punto, desglosado) | `/overview` → `fleet.byZone` | Availability | Igual que el anterior, agrupado por zona. |
| **Zonas con déficit o exceso** | Zonas con déficit o exceso de bicicletas y patinetes | `GET /api/v1/availability` + `GET /api/v1/analytics/demand?windowMinutes=60` + `GET /api/v1/zones` | Availability (disponibles), Analytics (demanda), Zones (nombres) | Disponibles ahora por zona y tipo, frente a las peticiones de la última hora del mart de demanda (`VehicleReserved` y `RideStarted` sin reserva). Ver sección 4. |
| **Órdenes** | Órdenes de mantenimiento y recolocación abiertas, en curso y completadas | `/overview` → `maintenanceOrders`, `relocationOrders` | Maintenance Orders y Relocation Orders (vía Analytics) | Recuento por estado de sus tablas de órdenes. |
| **Salud del sistema** | Servicios activos, errores recientes o eventos fallidos | `GET /api/v1/analytics/system-health` | Analytics | `/actuator/health` de cada servicio y mensajes en cada cola `urbanmove-*-dlq` (`failedEvents` es la suma). |
| **Fuentes de la instantánea** | (salud, complementa) | `/overview` → `sources` | Analytics | Qué dueños respondieron a tiempo. Si uno cae, su bloque sale vacío con el aviso "sin datos: el servicio no responde" y los demás paneles siguen. |
| **Demanda por franja** | Reservas y viajes por franja horaria, zona y tipo | `GET /api/v1/analytics/demand/series` | Analytics (`mart_demand`) | `VehicleReserved` y `RideStarted` sin reserva, en franjas de 15 min agrupadas por hora. |
| **Viajes por franja y rutas** | Reservas y viajes por franja horaria, zona y tipo | `GET /api/v1/analytics/rides` y `?groupBy=route` | Analytics (`mart_rides`) | `RideFinished`: número, duración media y coste por hora, origen, destino y tipo. |
| **Reservas por día** | Reservas por zona y tipo | `GET /api/v1/analytics/reservations` | Analytics (`mart_reservations`) | Creadas, usadas, canceladas, expiradas y tasa de expiración, a partir de `VehicleReserved`, `RideStarted`, `ReservationCancelled` y `ReservationExpired`. |
| **Mantenimiento por día** | (mantenimiento, en tendencia) | `GET /api/v1/analytics/maintenance` | Analytics (`mart_maintenance`) | `VehicleBatteryLow`, `VehicleWithdrawnForMaintenance` y `VehicleReturnedToService`: detecciones, retiradas, reincorporaciones y horas medias fuera de servicio. |
| **Recolocación por día** | (recolocación, en tendencia) | `GET /api/v1/analytics/operations` | Analytics (`mart_operations`) | `DemandHotspotDetected`, `RelocationOrderCreated` y `RelocationOrderCompleted`: hotspots, órdenes creadas y completadas y retraso medio. |
| **Estado de los marts** | (frescura de las tendencias) | `GET /api/v1/analytics/marts` | Analytics (`mart_refresh`) | Cuándo se actualizó cada mart y hasta dónde leyó el lago. Es lo que cambia "antes y después" de una ejecución de la Lambda de marts. |

**Filtros de las tendencias** (ampliación valorable de la sección 15): intervalo `desde`/`hasta` (por defecto las últimas 24 h; la página los envía en UTC aunque se elijan en hora local), zona y tipo de vehículo. Se aplican a los paneles cuyo mart admite ese filtro; el de mantenimiento ignora zona y tipo porque su mart no los lleva, y la página lo indica.

## 4. Zonas con déficit o exceso

Es el único indicador que no da un endpoint tal cual: se calcula en la página con dos datos que ya existen, sin endpoint nuevo.

*   **Disponibles ahora**, por zona y tipo: `GET /api/v1/availability` devuelve los recursos `AVAILABLE` con su `zoneId` y `vehicleType`, y la página los cuenta.
*   **Peticiones de la última hora**, por zona y tipo: `GET /api/v1/analytics/demand?windowMinutes=60`, el mismo dato que usa la Lambda de recolocación.

| Etiqueta | Regla | Lectura |
| :--- | :--- | :--- |
| **Déficit** | peticiones > disponibles | En la última hora se pidieron más recursos de los que hay ahora en la zona. |
| **Exceso** | disponibles − peticiones ≥ 3 | Aunque se repitiera la demanda de la última hora, sobrarían al menos 3: la zona puede ceder recursos. |
| **Equilibrada** | el resto | |

Salen todas las zonas de `GET /api/v1/zones`, también las que no tienen recursos ni demanda, para que una zona vacía con demanda se vea como déficit.

**Por qué en la página y no en Analytics:** es una comparación de dos números que ya devuelven dos endpoints existentes. Añadir un endpoint en Analytics para restar obligaría a tocar el servicio de otro miembro del equipo cerca de la congelación, sin ganar nada (YAGNI). Si el cálculo creciera, su sitio natural sería Analytics.

**Por qué no se usa la regla de la Lambda:** la Lambda de recolocación publica `DemandHotspotDetected` (y Relocation Orders crea la orden) cuando las peticiones superan un umbral **y** los disponibles bajan de otro (`REQUESTS_ABOVE` y `AVAILABLE_BELOW`, configurables en Terraform). Esa regla decide cuándo actuar; el dashboard solo informa del equilibrio. Las órdenes que han salido de esa regla se ven en el panel de órdenes y en "Recolocación por día".

## 5. Errores y degradación

*   Cada panel carga por su cuenta. Si una llamada falla, ese panel muestra el error con su identificador de correlación (`id: web-1a2b3c4d`, el mismo que se busca en el log del gateway con `cid=`) y los demás siguen funcionando.
*   Si `/overview` responde pero un dueño está caído, su bloque sale vacío y "Fuentes" lo marca como no disponible: es la degradación funcional de Analytics, visible en pantalla.
*   Si la sesión caduca, `api.js` la cierra y la página vuelve al login, igual que la app de usuarios.

## 6. Ficheros

Todos en `apps/web/public/`. Cada panel es un módulo que se engancha solo a la sesión de `ADMIN` (`onAdminChange`), así que añadir uno no obliga a tocar los demás.

| Fichero | Responsabilidad |
| :--- | :--- |
| `dashboard.html` | La página: login, aviso sin acceso, esqueleto de los paneles y estilos (claro y oscuro). |
| `dashboard.js` | Login de `ADMIN` y qué parte de la página se ve. Importa los paneles. |
| `admin.js` | Lo común a los paneles: `isAdmin`, `onAdminChange`, `poller` (recarga periódica que se pausa con la pestaña oculta) y `latestOnly` (descarta respuestas viejas). |
| `dash-view.js` | Pintado común: fichas con el cambio, tablas, estados con icono y texto, barras y formatos. |
| `dash-live.js` | Ahora mismo: flota, flota por zona, órdenes y fuentes (`/overview`, cada 10 s). |
| `dash-balance.js` | Zonas con déficit o exceso (availability, demanda y zonas, cada 10 s). |
| `dash-health.js` | Salud del sistema (`/system-health`, cada 10 s). |
| `dash-trends.js` | Tendencias: filtros, los cinco marts y su estado (cada 60 s y con "Consultar"). |

`apps/web/smoke-test.sh` comprueba que se sirven estos ficheros, que cada consulta del dashboard responde `403` a un usuario normal y, con el `ADMIN` inicial, `200`.
