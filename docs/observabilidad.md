# Observabilidad

Este documento cubre la sección 10 del enunciado: qué permite diagnosticar un flujo completo, desde la app hasta los eventos y los data marts, y dónde se ve cada cosa. No usa Prometheus ni trazas distribuidas; la razón y lo que se pierde están al final.

## 1. Qué pide el enunciado y dónde está

| Requisito | Qué hay | Cómo verlo |
| :--- | :--- | :--- |
| Logs estructurados con identificador de correlación | Todos los servicios imprimen `NIVEL [correlationId] mensaje` (`libs/common/.../logback-spring.xml`). El id lo pone `CorrelationIdFilter` en cada petición (el `X-Correlation-Id` del cliente o uno generado) y `EventConsumer` al procesar un evento. El gateway lo escribe como `cid=` en su log. Las Lambdas generan el suyo (`lambda-<nombre>-<uuid>`). | `docker logs urbanmove-<servicio>` y `docker logs urbanmove-web` |
| Métricas de reservas, viajes, recursos disponibles y órdenes | Recuento de eventos por tipo (`VehicleReserved`, `RideFinished`, `RelocationOrderCreated`...), flota por estado y órdenes por estado. | `scripts/metricas.sh` y el dashboard (`/dashboard.html`) |
| Evidencia de eventos enviados y consumidos | Cada servicio guarda lo que publica (`outbox_events`, con `published_at`) y lo que procesa (`processed_events`). Se cruzan por `eventId`. | `scripts/metricas.sh` (totales) y `scripts/rastrear.sh` (un flujo) |
| Consulta o captura de un data mart | Los cinco marts, con sus consultas y su `refreshed_at`. | Panel "Estado de los marts" y las tendencias del dashboard; `GET /api/v1/analytics/marts` |
| Dashboard con indicadores funcionales y técnicos actualizados durante la demo | Funcionales: flota, órdenes, demanda. Técnicos: servicios activos, mensajes en cada DLQ, eventos fallidos. Se recarga cada 10 s. | `http://localhost:8080/dashboard.html`, descrito en [dashboard.md](dashboard.md) |

## 2. Seguir un flujo de punta a punta

`scripts/rastrear.sh <correlation-id>` junta en una sola salida lo que dejó ese flujo:

1. la petición en el gateway (`cid=`),
2. las líneas de log de cada servicio con ese id,
3. los eventos que publicó (outbox del productor, con la hora de publicación),
4. qué servicios los han procesado y si cada evento está ya en `raw/` del Data Lake.

El id sale del log del gateway, de un mensaje de error (todos los errores de la API llevan `correlationId`) o de la cabecera `X-Correlation-Id` de la respuesta. Para un flujo concreto de la demo basta con enviarlo uno propio: `curl -H "X-Correlation-Id: demo-1" ...`.

Ejemplo de lectura: una reserva con `demo-1` debe mostrar la petición en el gateway, los logs de `reservations` y `availability`, un `VehicleReserved` publicado en la outbox de `reservations`, procesado por `history` (y por la ingesta, que lo copia a `raw/`; availability no lo consume, porque ya reservó el recurso por API). Si falta una pieza, ahí está el fallo: sin fila en la outbox, el servicio no llegó a guardar el evento; con fila sin `published_at`, el relay no pudo publicar; publicado pero sin consumidor, el mensaje espera en su cola o en su DLQ.

Los eventos que publican las Lambdas (`VehicleBatteryLow`, `DemandHotspotDetected`) no pasan por una outbox, porque una Lambda no tiene base de datos: se siguen por el id de la propia ejecución (`lambda-detection-...`, `lambda-relocation-...`) en los logs de la Lambda.

## 3. Métricas de un vistazo

`scripts/metricas.sh` imprime, sin cambiar nada:

- eventos enviados por servicio y tipo (publicados y pendientes),
- eventos procesados por servicio y tipo,
- mensajes esperando en cada cola y en su DLQ,
- flota por estado y órdenes por estado,
- cuándo se actualizó cada data mart.

Es la misma información que el dashboard, en texto para pegarla en el informe. Antes y después de una acción de la demo, la diferencia entre dos ejecuciones es la evidencia de que los eventos se enviaron y se consumieron.

## 4. Lo que no hay

- **No hay `/actuator/prometheus` ni Grafana.** Las métricas salen de las tablas de cada servicio y de las colas, no de contadores en memoria. La ventaja es que no se pierden al reiniciar un servicio y no añaden dependencias; lo que se pierde es la serie temporal (cada consulta es una foto, aunque el dashboard enseña el cambio entre recargas) y las métricas técnicas de JVM y HTTP.
- **No hay trazas distribuidas** (OpenTelemetry). El identificador de correlación hace de traza: une logs, eventos y Lambdas, pero no mide cuánto tarda cada salto.
- **Los logs son de texto, no JSON.** Se buscan por el id entre corchetes. Con un agregador (CloudWatch, Loki) habría que pasarlos a JSON.
- **Sin alarmas.** Un servicio caído o una DLQ con mensajes se ve en el dashboard (`/system-health`), pero nada avisa por sí solo. Para devolver a su cola los mensajes de una DLQ (por ejemplo, tras arreglar el fallo del consumidor), `scripts/reprocesar-dlq.sh <cola>` usa la operación nativa de SQS; sin argumentos, lista cuántos mensajes tiene cada DLQ. Es seguro repetirlo porque los consumidores son idempotentes.
