# Tolerancia a fallos: mecanismos y fallos simulados

Este documento cubre las secciones 7.1 y 11.5 del enunciado: qué mecanismos de tolerancia a fallos tiene UrbanMove, dónde están en el repositorio y los dos fallos que se provocan en la demo, cada uno con su script y su explicación de un minuto.

## 1. Mecanismos (el enunciado pide al menos cuatro)

| Mecanismo | Cómo está en UrbanMove | Dónde |
| :--- | :--- | :--- |
| **Persistencia antes del procesamiento secundario** | Cada servicio guarda el evento en su tabla `outbox_events` en la misma transacción que el cambio de estado. Un relay lo publica en SNS después. | [ADR-005](adr-005-outbox-consumidores.md), `libs/messaging` (`OutboxRelay`) |
| **Colas que desacoplan** | Cada consumidor lee de su propia cola SQS (`urbanmove-<consumidor>`), alimentada por el topic SNS. Si el consumidor está caído, los mensajes esperan. | `infra/terraform/main.tf` |
| **Reintentos controlados** | El relay reintenta con espera exponencial (de 1 s a 5 min) si SNS falla. SQS reentrega un mensaje cuyo procesamiento falla (visibility timeout). Las Lambdas programadas se repiten solas (cada minuto la de expiración, el refinado y los marts; cada 5 minutos la de recolocación), así que no necesitan reintentos propios. | `OutboxRelay`, `EventConsumer`, `lambdas.tf` |
| **Dead-letter queue** | Tras 3 intentos fallidos, el mensaje pasa a `urbanmove-<consumidor>-dlq`. Un mensaje que no es un evento válido va directo. `/system-health` cuenta los mensajes de cada DLQ y `scripts/reprocesar-dlq.sh <cola>` los devuelve a su cola. | `main.tf` (`max_receive_count`), `SqsDeadLetterQueues` |
| **Idempotencia** | El consumidor inserta el `eventId` en `processed_events` en la misma transacción que el efecto; un duplicado se descarta. Los marts se escriben sustituyendo la ventana entera, así que repetir una Lambda da el mismo resultado. | `EventConsumer`, `MartWriter`, [ADR-013](adr-013-capas-data-lake-y-data-marts.md) |
| **Timeouts y errores explícitos** | El gateway corta a los 3 s si no conecta y a los 10 s si no contesta. `/overview` consulta a cada servicio con 2 s de límite. Las llamadas síncronas entre servicios llevan timeout de conexión y de lectura, para que un servicio caído no cuelgue la petición del usuario. | `apps/web/nginx.conf`, `ServiceRestClients`, `OwnerHttp` |
| **Degradación funcional** | Si un servicio no contesta, `/overview` devuelve igualmente los demás bloques (el caído, `null`, y su fuente `DOWN`). En el gateway, un servicio caído solo rompe su propia ruta (502). | `OverviewService` |

Lo que **no** hay, para ser honestos en la defensa: los contenedores de los servicios no tienen `restart` ni `healthcheck` propio en `docker-compose.yaml` (solo PostgreSQL y LocalStack). El estado de cada servicio sí se vigila desde Analytics (`/system-health`, que consulta `/actuator/health`), pero un contenedor parado no se reinicia solo.

## 2. Fallo 1: se cae History

`scripts/fallo-historial-caido.sh` (requiere el sistema levantado, `terraform apply` y `apps/web/seed.sh`; para `urbanmove-history` y lo vuelve a arrancar).

**Qué se simula.** Se para el contenedor de History, un componente no crítico, y se ejecuta un flujo de usuario completo: reservar, confirmar, iniciar y finalizar un viaje.

**Qué ocurre.**
1. El historial responde 502 por el gateway. Solo esa ruta falla; el log del gateway guarda el error con el `X-Correlation-Id` de la petición (`docker logs urbanmove-web | grep cid=<id>`).
2. Reservar, iniciar y finalizar siguen funcionando, y availability y reservations siguen recibiendo sus eventos.
3. Los tres eventos (`VehicleReserved`, `RideStarted`, `RideFinished`) están en la outbox de su productor, marcados como publicados, y esperan en la cola `urbanmove-history`. La DLQ no cambia: esperar no es fallar. Si History estaba haciendo long polling al pararla, SQS puede haberle entregado un mensaje que ya no procesará: queda "en vuelo" (invisible) hasta que vence el visibility timeout de 30 s y entonces vuelve a la cola. Por eso el script cuenta mensajes visibles más en vuelo (`queue_total` en `scripts/demo-lib.sh`).
4. Al arrancar History, consume lo pendiente y el historial queda con las 3 entradas, sin duplicados. El mensaje que estaba en vuelo puede llegar unos 30 s más tarde que los otros dos, así que hay que esperar a los tres, no solo al último.

**Explicación de un minuto.** Nadie llama a History: solo lee eventos. Cada evento se guarda primero en la outbox del servicio que lo produce, en la misma transacción que el cambio, y de ahí sale a SNS y a una cola SQS propia de History. Con History caído, los mensajes se acumulan en la cola sin perderse; reservas y viajes no se enteran. Al volver, History lee la cola y se pone al día. Si recibiera un evento dos veces, `processed_events` lo descartaría.

**Qué pregunta de la defensa responde:** "qué ocurre si un servicio cae", "por qué los datos se envían por eventos y no por llamadas".

## 3. Fallo 2: la Lambda de marts falla porque Analytics está caído

`scripts/fallo-marts-analytics-caido.sh` (requiere la Lambda `urbanmove-datalake-marts` desplegada y que el refinado haya dejado su marca; para `urbanmove-analytics` y lo vuelve a arrancar).

**Qué se simula.** Con Analytics parado se invoca la Lambda de marts, que intenta escribir los cinco marts en Analytics.

**Qué ocurre.**
1. La invocación termina con error (`FunctionError`) y su log lleva el identificador `lambda-marts-<uuid>` con el mart que falló y el motivo.
2. `mart_refresh` no cambia: los marts se quedan como estaban. El dato está anticuado, no corrompido, y Analytics muestra cuánto con `dataUpTo` y `refreshed_at`.
3. La operación sigue: availability responde con normalidad.
4. Al volver Analytics, la siguiente ejecución (cada minuto, o a mano) termina bien y `mart_refresh` avanza. Justo al volver, la Lambda puede fallar unos segundos más (Java guarda en caché la IP de `analytics` y el contenedor reiniciado puede tener otra), así que el script reintenta cada 5 s durante un minuto, que es lo que haría EventBridge. Una ejecución más no cambia el número de filas.

**Explicación de un minuto.** La Lambda solo lee del Data Lake y escribe en Analytics, y ningún servicio operacional depende de ella. Si falla, no hay reintento propio (`maximum_retry_attempts = 0`), porque no hace falta: cada ejecución recalcula las mismas ventanas completas desde el Data Lake y Analytics las sustituye en una transacción. La ejecución siguiente repara el hueco sin reproceso manual, y repetirla no duplica nada.

**Qué pregunta de la defensa responde:** "qué ocurre si una Lambda falla temporalmente", "qué ocurre si se duplica un evento o se repite una ejecución", "por qué la analítica no bloquea reservas y viajes".

## 4. Cómo se relaciona con la sección 11.5

| Paso del enunciado | Fallo 1 | Fallo 2 |
| :--- | :--- | :--- |
| Se provoca la indisponibilidad de un componente no crítico | History parado | Analytics parado |
| El error queda con identificador de correlación | Log del gateway (`cid=`) | Log de la Lambda (`lambda-marts-<uuid>`) |
| Los eventos críticos no se pierden | Outbox y cola SQS | Data Lake (la Lambda solo lo lee) |
| Se recupera o se puede reprocesar | History consume lo pendiente | La siguiente ejecución reconstruye la ventana |
| Qué evita que el fallo se propague | Nadie llama a History; eventos por cola | Nadie depende de la Lambda; escritura idempotente |

Los scripts imprimen cada comprobación como `OK` o `FALLO` y terminan con código distinto de cero si alguna falla, así sirven también como evidencia reproducible.

Ambos scripts se han ejecutado contra el sistema real (Docker Compose y LocalStack) desde Git Bash en Windows y terminan con "Fallo simulado superado". Dos detalles de esa plataforma: `awslocal` va con `MSYS_NO_PATHCONV=1`, porque Git Bash convertiría `/tmp/...` en una ruta de Windows antes de llegar al contenedor, y no se usa `--cli-binary-format`, porque el CLI de LocalStack es la v1 y esa opción solo existe en la v2.
