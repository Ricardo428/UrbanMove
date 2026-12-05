# shellcheck shell=bash
# shellcheck disable=SC2034 # TOKEN, STATUS y BODY los lee el script que carga esta biblioteca
# Funciones comunes de los scripts de fallos simulados (sección 11.5 del enunciado). Se cargan con "source".
# Mismas convenciones que apps/web/e2e-flow.sh: la API se llama por el gateway, cada paso lleva su propio
# X-Correlation-Id y la evidencia sale de PostgreSQL y de SQS, sin leer el .env.

failures=0

ok() { echo "  OK    $1"; }
fail() { echo "  FALLO $1"; failures=$((failures + 1)); }

# call <paso> <método> <ruta> [cuerpo] [token]: deja el código en STATUS y el cuerpo en BODY.
# El cuerpo va por la entrada estándar: en Windows, un argumento con tildes llega a curl mal codificado.
call() {
    local step="$1" method="$2" path="$3" body="${4:-}" token="${5:-}"
    local args=(-s --max-time 15 -X "$method" -H "X-Correlation-Id: $RUN-$step" -w '\n%{http_code}')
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

# field <campo>: el primer valor de texto de ese campo en BODY.
field() {
    printf '%s' "$BODY" | grep -o "\"$1\":\"[^\"]*\"" | head -n 1 | cut -d '"' -f 4
}

# sql <base de datos> <consulta>: el usuario de PostgreSQL lo pone el propio contenedor.
sql() {
    docker exec -e QUERY="$2" urbanmove-postgres sh -c 'psql -U "$POSTGRES_USER" -d "$0" -AtF " | " -c "$QUERY"' "$1"
}

# queue_size <cola>: mensajes visibles (esperando a un consumidor) en urbanmove-<cola>.
queue_size() {
    docker exec urbanmove-localstack awslocal sqs get-queue-attributes \
        --queue-url "http://localhost:4566/000000000000/urbanmove-$1" \
        --attribute-names ApproximateNumberOfMessages \
        --query Attributes.ApproximateNumberOfMessages --output text 2>/dev/null
}

# queue_total <cola>: mensajes visibles más los que están en vuelo en urbanmove-<cola>. Un mensaje en vuelo ya se
# entregó a un consumidor pero nadie lo ha borrado: vuelve a ser visible cuando vence su visibility timeout. Pasa,
# por ejemplo, si el consumidor se para con un long polling abierto y SQS le entrega un mensaje que ya no procesará.
queue_total() {
    local visible in_flight
    read -r visible in_flight < <(docker exec urbanmove-localstack awslocal sqs get-queue-attributes \
        --queue-url "http://localhost:4566/000000000000/urbanmove-$1" \
        --attribute-names ApproximateNumberOfMessages ApproximateNumberOfMessagesNotVisible \
        --query '[Attributes.ApproximateNumberOfMessages, Attributes.ApproximateNumberOfMessagesNotVisible]' \
        --output text 2>/dev/null)
    echo $(( ${visible:-0} + ${in_flight:-0} ))
}

# wait_for <descripción> <ruta> <texto> <token> [intentos]: los efectos de un evento llegan un momento después.
wait_for() {
    local attempts="${5:-20}"
    for _ in $(seq 1 "$attempts"); do
        if curl -s --max-time 10 -H "Authorization: Bearer $4" "$BASE_URL$2" | grep -q "$3"; then
            ok "$1"
            return
        fi
        sleep 1
    done
    fail "$1: $2 no llega a contener $3"
}

# require_running <contenedor>...: sale si el sistema no está levantado.
require_running() {
    for container in "$@"; do
        if [ "$(docker inspect -f '{{.State.Running}}' "$container" 2>/dev/null)" != "true" ]; then
            echo "ERROR: $container no está en marcha. Levanta el sistema (README, paso 5) y vuelve a ejecutar." >&2
            exit 1
        fi
    done
}

# login_new_user: registra un usuario nuevo y deja su token en TOKEN.
login_new_user() {
    local email user_json
    email="fallo-$(date +%s)@urbanmove.test"
    user_json="{\"email\":\"$email\",\"password\":\"password123\"}"
    call register POST /api/v1/identity/register "$user_json"
    expect 201 "registro de $email"
    call login POST /api/v1/identity/login "$user_json"
    expect 200 "login"
    TOKEN=$(field token)
}
