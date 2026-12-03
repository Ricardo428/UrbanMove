#!/usr/bin/env bash
# Flujo de usuario de extremo a extremo (sección 11.1 del enunciado), a través del gateway como la web,
# y la evidencia de lo que pasa detrás: eventos en las outbox, quién los consume, su copia en el Data Lake (raw/) y el historial.
# Cada paso lleva su propio X-Correlation-Id (e2e-<hora>-<paso>) para seguirlo por los servicios y los logs.
# Requiere el sistema levantado, terraform apply y seed.sh. Uso: apps/web/e2e-flow.sh [url-base]
set -u

BASE_URL="${1:-http://localhost:8080}"
RUN="e2e-$(date +%H%M%S)"
failures=0

ok() { echo "  OK    $1"; }
fail() { echo "  FALLO $1"; failures=$((failures + 1)); }

# call <paso> <método> <ruta> [cuerpo] [token]: deja el código en STATUS y el cuerpo en BODY.
# El cuerpo va por la entrada estándar: en Windows, un argumento con tildes llega a curl mal codificado.
call() {
    local step="$1" method="$2" path="$3" body="${4:-}" token="${5:-}"
    local args=(-s --max-time 10 -X "$method" -H "X-Correlation-Id: $RUN-$step" -w '\n%{http_code}')
    [ -n "$body" ] && args+=(-H 'Content-Type: application/json' --data-binary @-)
    [ -n "$token" ] && args+=(-H "Authorization: Bearer $token")
    local response
    response=$(printf '%s' "$body" | curl "${args[@]}" "$BASE_URL$path")
    STATUS="${response##*$'\n'}"
    BODY="${response%$'\n'*}"
}

expect() {
    if [ "$STATUS" = "$1" ]; then ok "$2 ($STATUS)"; else fail "$2: $STATUS, se esperaba $1. $BODY"; fi
}

field() {
    printf '%s' "$BODY" | grep -o "\"$1\":\"[^\"]*\"" | head -n 1 | cut -d '"' -f 4
}

# sql <base de datos> <consulta>: el usuario de PostgreSQL lo pone el propio contenedor (no se lee .env).
sql() {
    docker exec -e QUERY="$2" urbanmove-postgres sh -c 'psql -U "$POSTGRES_USER" -d "$0" -AtF " | " -c "$QUERY"' "$1"
}

# in_datalake <tipo> <eventId>: la Lambda de ingesta copia cada evento a
# raw/event_date=.../event_type=<tipo>/source=.../<eventId>.json (ADR-010). Se le dan unos segundos.
in_datalake() {
    for _ in $(seq 1 20); do
        if docker exec urbanmove-localstack awslocal s3 ls "s3://urbanmove-datalake/raw/" --recursive 2>/dev/null |
            grep -q "event_type=$1/.*/$2.json"; then
            ok "Data Lake: $1 guardado en raw/ (…/$2.json)"
            return
        fi
        sleep 1
    done
    fail "Data Lake: $1 ($2) no aparece en raw/ (¿desplegada la Lambda de ingesta? deploy_ingest_lambda=true)"
}

# wait_for <descripción> <ruta> <texto> <token>: los efectos de un evento llegan un momento después.
wait_for() {
    for _ in $(seq 1 20); do
        if curl -s --max-time 10 -H "Authorization: Bearer $4" "$BASE_URL$2" | grep -q "$3"; then
            ok "$1"
            return
        fi
        sleep 1
    done
    fail "$1: $2 no llega a contener $3"
}

echo "1. El usuario se registra e inicia sesión (identity)"
EMAIL="e2e-$(date +%s)@urbanmove.test"
USER_JSON="{\"email\":\"$EMAIL\",\"password\":\"password123\"}"
call 1 POST /api/v1/identity/register "$USER_JSON"
expect 201 "registro de $EMAIL"
call 2 POST /api/v1/identity/login "$USER_JSON"
expect 200 "login"
TOKEN=$(field token)

echo "2. Consulta los vehículos disponibles en una zona (zones + availability)"
call 3 GET "/api/v1/availability?zoneId=zone-centro" "" "$TOKEN"
ORIGIN=zone-centro DESTINATION=zone-norte
if [ -z "$(field vehicleId)" ]; then
    # Centro vacío por ejecuciones anteriores: se hace al revés y los vehículos vuelven.
    call 3 GET "/api/v1/availability?zoneId=zone-norte" "" "$TOKEN"
    ORIGIN=zone-norte DESTINATION=zone-centro
fi
expect 200 "vehículos disponibles en $ORIGIN"
VEHICLE=$(field vehicleId)
[ -n "$VEHICLE" ] && ok "elegido $VEHICLE" || fail "no hay vehículos disponibles (¿falta seed.sh?)"

echo "3. Reserva el vehículo (reservations → availability por API, síncrono)"
call 4 POST /api/v1/reservations "{\"vehicleId\":\"$VEHICLE\"}" "$TOKEN"
expect 201 "reserva"
RESERVATION=$(field reservationId)
call 5 POST "/api/v1/reservations/$RESERVATION/confirm" "" "$TOKEN"
expect 200 "confirmación de $RESERVATION"

echo "4. Inicia el viaje con la reserva (rides → reservations y availability por API)"
call 6 POST /api/v1/rides/start "{\"vehicleId\":\"$VEHICLE\",\"reservationId\":\"$RESERVATION\"}" "$TOKEN"
expect 201 "inicio del viaje"
RIDE=$(field rideId)
wait_for "RideStarted → reservations marca $RESERVATION como USED" \
    "/api/v1/reservations/$RESERVATION" '"status":"USED"' "$TOKEN"

echo "5. Finaliza el viaje en otra zona (rides → zones por API)"
call 7 POST "/api/v1/rides/$RIDE/finish" "{\"destinationZoneId\":\"$DESTINATION\"}" "$TOKEN"
MINUTES=$(printf '%s' "$BODY" | grep -o '"durationMinutes":[0-9]*' | cut -d: -f2)
COST=$(printf '%s' "$BODY" | grep -o '"preliminaryCost":[0-9.]*' | cut -d: -f2)
expect 200 "fin de $RIDE en $DESTINATION: $MINUTES min, $COST €"
wait_for "RideFinished → availability deja $VEHICLE libre" "/api/v1/availability/$VEHICLE" '"status":"AVAILABLE"' "$TOKEN"
wait_for "  y en la zona de destino $DESTINATION" "/api/v1/availability/$VEHICLE" "\"zoneId\":\"$DESTINATION\"" "$TOKEN"

echo "6. Eventos generados: outbox de cada productor, quién los consume y la cola del Data Lake"
sleep 2 # deja al relay publicar lo último
# events <base> <paso> <tipo>: el evento de ese paso está en la outbox del productor y ya se publicó.
events() {
    local row
    row=$(sql "$1" "SELECT event_id, published_at IS NOT NULL FROM outbox_events
                     WHERE body ->> 'correlationId' = '$RUN-$2' AND event_type = '$3'")
    if [ "${row##* | }" = "t" ]; then
        ok "$3 en la outbox de $1 y publicado en SNS (eventId ${row%% | *})"
        EVENT_ID="${row%% | *}"
    else
        fail "$3 no está publicado desde $1: '$row'"
        EVENT_ID=""
    fi
}
# consumed <base> <tipo>: el consumidor guardó el eventId en processed_events (idempotencia).
# Cada consumidor lee su cola a su ritmo, así que se le dan unos segundos.
consumed() {
    if [ -n "$EVENT_ID" ]; then
        for _ in $(seq 1 10); do
            if [ -n "$(sql "$1" "SELECT 1 FROM processed_events WHERE event_id = '$EVENT_ID'")" ]; then
                ok "  consumido por ${1%_db} (processed_events)"
                return
            fi
            sleep 1
        done
    fi
    fail "  $2 no aparece en processed_events de $1"
}

# Un mismo evento lo consumen varios servicios, cada uno desde su propia cola.
events identity_db 1 UserRegistered
USER_REGISTERED_EVENT="$EVENT_ID"
events reservations_db 4 VehicleReserved
consumed history_db VehicleReserved
events rides_db 6 RideStarted
consumed reservations_db RideStarted
consumed history_db RideStarted
events rides_db 7 RideFinished
RIDE_FINISHED_EVENT="$EVENT_ID"
consumed availability_db RideFinished
consumed history_db RideFinished

# Los mismos eventos llegan al Data Lake por su propia cola (urbanmove-datalake-ingest) y la Lambda de ingesta.
in_datalake UserRegistered "$USER_REGISTERED_EVENT"
in_datalake RideFinished "$RIDE_FINISHED_EVENT"

echo "7. Consulta su historial (history, alimentado por eventos)"
wait_for "RideFinished → history lo guarda en el historial del usuario" \
    "/api/v1/history/me" "$RIDE_FINISHED_EVENT" "$TOKEN"
call 8 GET /api/v1/history/me "" "$TOKEN"
expect 200 "historial del usuario"
# field devuelve el primer "type": el de la entrada más reciente.
[ "$(field type)" = "RideFinished" ] && ok "  lo más reciente primero (orden por occurredAt)" \
    || fail "  la primera entrada es $(field type), se esperaba RideFinished"
ENTRIES=$(printf '%s' "$BODY" | grep -o '"eventId"' | wc -l)
[ "$ENTRIES" -eq 3 ] && ok "  3 entradas: VehicleReserved, RideStarted y RideFinished" \
    || fail "  $ENTRIES entradas, se esperaban 3"
case "$BODY" in
    *"$USER_REGISTERED_EVENT"*) fail "  UserRegistered está en el historial, y history no lo consume" ;;
    *) ok "  sin UserRegistered: history no consume ese evento" ;;
esac

echo
echo "Para seguir una petición en los logs: docker compose logs | grep $RUN-6"
if [ "$failures" -gt 0 ]; then
    echo "$failures comprobación(es) fallida(s)"
    exit 1
fi
echo "Flujo 11.1 completo"
