#!/usr/bin/env bash
# shellcheck disable=SC2034,SC2154 # BASE_URL, RUN y failures se comparten con demo-lib.sh
# Fallo simulado 1 (sección 11.5): se cae History, un componente no crítico, en mitad de un flujo de usuario.
#
# Qué se demuestra:
#   - reservar, iniciar y finalizar un viaje siguen funcionando: ningún servicio llama a History, solo publica eventos;
#   - los eventos no se pierden: salen de la outbox de reservations y rides a SNS y esperan en la cola de History;
#   - el error queda con identificador de correlación en el log del gateway (la ruta de History responde 502);
#   - al volver, History consume lo que esperaba y el historial queda completo, sin duplicados.
#
# Requiere el sistema levantado, terraform apply y seed.sh. Para el contenedor urbanmove-history y lo vuelve a arrancar.
# Uso: scripts/fallo-historial-caido.sh [url-base]   (por defecto http://localhost:8080)
set -u

BASE_URL="${1:-http://localhost:8080}"
RUN="fallo-hist-$(date +%H%M%S)"
# shellcheck source=demo-lib.sh
source "$(dirname "$0")/demo-lib.sh"

require_running urbanmove-history urbanmove-rides urbanmove-reservations urbanmove-postgres urbanmove-localstack

# Si el script se interrumpe, History no se queda parado.
restore() { docker start urbanmove-history >/dev/null 2>&1; }
trap restore EXIT

echo "0. Preparación: usuario de prueba y un vehículo libre"
login_new_user
call vehicles GET "/api/v1/availability?zoneId=zone-centro" "" "$TOKEN"
ORIGIN=zone-centro DESTINATION=zone-norte
if [ -z "$(field vehicleId)" ]; then
    call vehicles GET "/api/v1/availability?zoneId=zone-norte" "" "$TOKEN"
    ORIGIN=zone-norte DESTINATION=zone-centro
fi
VEHICLE=$(field vehicleId)
if [ -z "$VEHICLE" ]; then
    echo "ERROR: no hay vehículos disponibles (¿falta apps/web/seed.sh?)" >&2
    exit 1
fi
ok "vehículo $VEHICLE en $ORIGIN"
QUEUE_BEFORE=$(queue_total history)
DLQ_BEFORE=$(queue_size history-dlq)
echo "  cola urbanmove-history: $QUEUE_BEFORE mensajes (visibles o en vuelo); su DLQ: $DLQ_BEFORE"

echo "1. Se cae History"
docker stop urbanmove-history >/dev/null && ok "contenedor urbanmove-history parado"
call history GET /api/v1/history/me "" "$TOKEN"
case "$STATUS" in
    502 | 504) ok "el gateway responde $STATUS solo en la ruta de History (cid=$RUN-history)" ;;
    *) fail "el historial responde $STATUS con History parado, se esperaba 502 o 504" ;;
esac

echo "2. El flujo de usuario sigue funcionando sin History"
call reserve POST /api/v1/reservations "{\"vehicleId\":\"$VEHICLE\"}" "$TOKEN"
expect 201 "reserva"
RESERVATION=$(field reservationId)
call confirm POST "/api/v1/reservations/$RESERVATION/confirm" "" "$TOKEN"
expect 200 "confirmación de $RESERVATION"
call start POST /api/v1/rides/start "{\"vehicleId\":\"$VEHICLE\",\"reservationId\":\"$RESERVATION\"}" "$TOKEN"
expect 201 "inicio del viaje"
RIDE=$(field rideId)
wait_for "RideStarted → reservations marca $RESERVATION como USED" \
    "/api/v1/reservations/$RESERVATION" '"status":"USED"' "$TOKEN"
call finish POST "/api/v1/rides/$RIDE/finish" "{\"destinationZoneId\":\"$DESTINATION\"}" "$TOKEN"
expect 200 "fin del viaje $RIDE en $DESTINATION"
wait_for "RideFinished → availability deja $VEHICLE libre en $DESTINATION" \
    "/api/v1/availability/$VEHICLE" "\"zoneId\":\"$DESTINATION\"" "$TOKEN"

echo "3. Los eventos no se han perdido: están publicados y esperan en la cola de History"
sleep 2 # deja al relay publicar lo último
EVENT_IDS=()
# outbox_event <base> <paso> <tipo>: el evento de ese paso está en la outbox del productor y ya salió a SNS.
outbox_event() {
    local row
    row=$(sql "$1" "SELECT event_id, published_at IS NOT NULL FROM outbox_events
                     WHERE body ->> 'correlationId' = '$RUN-$2' AND event_type = '$3'")
    if [ "${row##* | }" = "t" ]; then
        ok "$3 en la outbox de $1 y publicado en SNS (eventId ${row%% | *}, cid=$RUN-$2)"
        EVENT_IDS+=("${row%% | *}")
    else
        fail "$3 no está publicado desde $1: '$row'"
    fi
}
outbox_event reservations_db reserve VehicleReserved
outbox_event rides_db start RideStarted
outbox_event rides_db finish RideFinished

WAITING=0
for _ in $(seq 1 15); do
    WAITING=$(( $(queue_total history) - QUEUE_BEFORE ))
    [ "$WAITING" -ge 3 ] && break
    sleep 1
done
if [ "$WAITING" -ge 3 ]; then
    ok "cola urbanmove-history: $WAITING mensajes más que al empezar (visibles o en vuelo), esperando a que vuelva el consumidor"
else
    fail "cola urbanmove-history: solo $WAITING mensajes más, se esperaban 3"
fi
DLQ_NOW=$(queue_size history-dlq)
[ "$DLQ_NOW" = "$DLQ_BEFORE" ] && ok "su DLQ sigue en $DLQ_NOW: esperar no es fallar, nadie los ha rechazado" \
    || fail "la DLQ de History pasó de $DLQ_BEFORE a $DLQ_NOW"

echo "4. History vuelve y se pone al día"
docker start urbanmove-history >/dev/null && ok "contenedor urbanmove-history arrancado"
# Se espera a los tres eventos, no solo al último: el que estaba en vuelo al parar History (entregado a un long
# polling que ya no lo procesará) no vuelve a la cola hasta que vence su visibility timeout (30 s), y puede llegar
# después de los otros dos.
EVENT_TYPES=(VehicleReserved RideStarted RideFinished)
for i in 0 1 2; do
    wait_for "el historial del usuario contiene el ${EVENT_TYPES[$i]} que se publicó con History caído" \
        /api/v1/history/me "${EVENT_IDS[$i]:-sin-evento}" "$TOKEN" 120
done
call history2 GET /api/v1/history/me "" "$TOKEN"
expect 200 "historial del usuario"
ENTRIES=$(printf '%s' "$BODY" | grep -o '"eventId"' | wc -l)
[ "$ENTRIES" -eq 3 ] && ok "3 entradas: VehicleReserved, RideStarted y RideFinished, sin duplicados" \
    || fail "$ENTRIES entradas, se esperaban 3"
for id in "${EVENT_IDS[@]}"; do
    [ -n "$(sql history_db "SELECT 1 FROM history_entries WHERE event_id = '$id'")" ] \
        && ok "evento $id guardado en history_db" || fail "evento $id no está en history_db"
done
for _ in $(seq 1 20); do
    [ "$(queue_total history)" = "$QUEUE_BEFORE" ] && break
    sleep 1
done
[ "$(queue_total history)" = "$QUEUE_BEFORE" ] && ok "cola urbanmove-history vacía otra vez ($QUEUE_BEFORE)" \
    || fail "la cola de History sigue en $(queue_total history), esperaba $QUEUE_BEFORE"

echo
echo "Qué evita que el fallo se propague: History solo lee eventos (nadie la llama), y cada evento sale primero de la"
echo "outbox del productor y espera en una cola SQS propia. Con el consumidor caído los mensajes se acumulan sin perderse."
echo "El error de la petición al historial queda en el log del gateway: docker logs urbanmove-web | grep cid=$RUN-history"
if [ "$failures" -gt 0 ]; then
    echo "$failures comprobación(es) fallida(s)"
    exit 1
fi
echo "Fallo simulado superado"
