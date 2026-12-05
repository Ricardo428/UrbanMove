#!/usr/bin/env bash
# shellcheck disable=SC2034,SC2154 # BASE_URL, RUN y failures se comparten con demo-lib.sh
# Fallo simulado 2 (sección 11.5): la Lambda de data marts falla porque Analytics, su destino, está caído.
#
# Qué se demuestra:
#   - la invocación consta como fallida y su log lleva el identificador de correlación (lambda-marts-<uuid>);
#   - los marts no se corrompen: se quedan como estaban (con su marca refreshed_at) y las operaciones siguen;
#   - no hay que reprocesar nada a mano: la ejecución siguiente (cada minuto) reconstruye la misma ventana, y
#     repetirla no duplica filas porque Analytics sustituye la ventana entera en una transacción.
#
# Requiere el sistema levantado, terraform apply con la Lambda de marts desplegada y al menos una ejecución del
# refinado (deja la marca curated/_meta/refinement.json). Para urbanmove-analytics y lo vuelve a arrancar.
# Uso: scripts/fallo-marts-analytics-caido.sh [url-base]   (por defecto http://localhost:8080)
set -u

BASE_URL="${1:-http://localhost:8080}"
RUN="fallo-marts-$(date +%H%M%S)"
LAMBDA=urbanmove-datalake-marts
# shellcheck source=demo-lib.sh
source "$(dirname "$0")/demo-lib.sh"

require_running urbanmove-analytics urbanmove-postgres urbanmove-localstack

restore() { docker start urbanmove-analytics >/dev/null 2>&1; }
trap restore EXIT

# MSYS_NO_PATHCONV: en Git Bash (Windows), /tmp/... se convertiría en una ruta de Windows antes de llegar al contenedor.
awslocal() { MSYS_NO_PATHCONV=1 docker exec urbanmove-localstack awslocal "$@"; }

if ! awslocal lambda get-function --function-name "$LAMBDA" >/dev/null 2>&1; then
    echo "ERROR: la Lambda $LAMBDA no está desplegada (infra/terraform/README.md)." >&2
    exit 1
fi
if ! awslocal s3 ls s3://urbanmove-datalake/curated/_meta/refinement.json >/dev/null 2>&1; then
    echo "ERROR: el refinado aún no ha dejado su marca; sin ella la Lambda de marts no escribe nada." >&2
    echo "       Espera un minuto a que corra o invócalo (infra/terraform/README.md)." >&2
    exit 1
fi

# invoke_marts: deja en FUNCTION_ERROR el tipo de error ("None" si fue bien) y en LOG el final del log de la Lambda.
invoke_marts() {
    local out
    out=$(awslocal lambda invoke --function-name "$LAMBDA" --log-type Tail \
        --payload '{}' /tmp/marts-out.json --query '[FunctionError,LogResult]' --output text)
    FUNCTION_ERROR="${out%%$'\t'*}"
    LOG=$(printf '%s' "${out##*$'\t'}" | base64 -d 2>/dev/null)
}

refreshed() { sql analytics_db "SELECT mart, refreshed_at FROM mart_refresh ORDER BY mart"; }

echo "0. Estado de partida: una ejecución correcta"
invoke_marts
if [ "$FUNCTION_ERROR" = "None" ]; then
    ok "Lambda $LAMBDA ejecutada sin errores"
else
    fail "la ejecución previa ya falla ($FUNCTION_ERROR): arregla eso antes de simular nada"
fi
DEMAND_ROWS=$(sql analytics_db "SELECT count(*) FROM mart_demand")
echo "  filas en mart_demand: $DEMAND_ROWS"

echo "1. Se cae Analytics"
docker stop urbanmove-analytics >/dev/null && ok "contenedor urbanmove-analytics parado"
# La marca de cada mart se anota con Analytics ya parado: la ejecución programada de cada minuto ya no puede cambiarla.
BEFORE=$(refreshed)
echo "$BEFORE" | sed 's/^/  /'

echo "2. La Lambda falla y lo deja registrado"
invoke_marts
if [ -n "$FUNCTION_ERROR" ] && [ "$FUNCTION_ERROR" != "None" ]; then
    ok "la invocación consta como fallida ($FUNCTION_ERROR), no como un éxito silencioso"
else
    fail "la Lambda no falló con Analytics caído"
fi
CID=$(printf '%s' "$LOG" | grep -o 'lambda-marts-[0-9a-f-]*' | head -n 1)
if [ -n "$CID" ]; then
    ok "el log lleva el identificador de correlación $CID"
    printf '%s\n' "$LOG" | grep "$CID" | head -n 3 | sed 's/^/    /'
else
    fail "el log de la Lambda no trae identificador de correlación"
fi

echo "3. Nada se corrompe y el resto del sistema sigue"
if [ "$(refreshed)" = "$BEFORE" ]; then
    ok "mart_refresh no ha cambiado: los marts siguen como estaban, sin escrituras a medias"
else
    fail "mart_refresh cambió con Analytics caído"
fi
login_new_user
call vehicles GET "/api/v1/availability" "" "$TOKEN"
expect 200 "availability responde con la analítica caída (la analítica no bloquea la operación)"
call analytics GET /api/v1/analytics/overview "" "$TOKEN"
case "$STATUS" in
    502 | 504) ok "el gateway responde $STATUS solo en la ruta de Analytics (cid=$RUN-analytics)" ;;
    *) fail "analytics responde $STATUS, se esperaba 502 o 504" ;;
esac

echo "4. Analytics vuelve y la Lambda se recupera sola"
docker start urbanmove-analytics >/dev/null && ok "contenedor urbanmove-analytics arrancado"
UP=no
for _ in $(seq 1 90); do
    code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$BASE_URL/api/v1/analytics/overview")
    [ "$code" = "401" ] && { UP=yes; break; }
    sleep 1
done
[ "$UP" = yes ] && ok "Analytics responde otra vez" || fail "Analytics no vuelve en 90 s"
# Se reintenta durante un minuto, como hace EventBridge con la ejecución programada. Justo al volver, la Lambda
# (que sigue caliente) puede fallar unos segundos: Java guarda en caché la IP de "analytics" y el contenedor
# reiniciado puede tener otra.
for attempt in $(seq 1 12); do
    invoke_marts
    [ "$FUNCTION_ERROR" = "None" ] && break
    sleep 5
done
if [ "$FUNCTION_ERROR" = "None" ]; then
    ok "la Lambda vuelve a terminar bien (intento $attempt), sin reproceso manual"
else
    fail "la Lambda sigue fallando un minuto después de recuperar Analytics ($FUNCTION_ERROR)"
fi
AFTER=$(refreshed)
if [ "$AFTER" != "$BEFORE" ]; then
    ok "mart_refresh avanza: los marts se han reconstruido"
    echo "$AFTER" | sed 's/^/  /'
else
    fail "mart_refresh sigue igual tras la recuperación"
fi

echo "5. Repetir la ejecución no duplica datos"
invoke_marts
AGAIN=$(sql analytics_db "SELECT count(*) FROM mart_demand")
if [ "$FUNCTION_ERROR" = "None" ] && [ "$AGAIN" = "$DEMAND_ROWS" ]; then
    ok "mart_demand sigue con $AGAIN filas: Analytics sustituye la ventana entera, no suma"
else
    fail "tras repetir, mart_demand tiene $AGAIN filas (antes $DEMAND_ROWS) o la Lambda falló ($FUNCTION_ERROR)"
fi

echo
echo "Qué evita que el fallo se propague: la Lambda solo lee del Data Lake y escribe en Analytics; ningún servicio"
echo "operacional depende de ella. Si falla, el dato queda anticuado (dataUpTo/refreshed_at lo muestran), no incorrecto,"
echo "y como cada ejecución recalcula la misma ventana de forma idempotente, la siguiente repara el hueco."
if [ "$failures" -gt 0 ]; then
    echo "$failures comprobación(es) fallida(s)"
    exit 1
fi
echo "Fallo simulado superado"
