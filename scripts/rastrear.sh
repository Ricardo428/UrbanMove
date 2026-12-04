#!/usr/bin/env bash
# Sigue un flujo de punta a punta por su identificador de correlación (sección 10 del enunciado: "diagnosticar
# un flujo completo desde la app hasta los eventos y data marts").
#
# Para un X-Correlation-Id muestra: la petición en el gateway, las líneas de log de cada servicio, los eventos
# que ese flujo publicó (outbox del productor), quién los ha procesado y si llegaron a raw/ del Data Lake.
# Solo lee: no cambia nada. Requiere el sistema levantado.
#
# Uso: scripts/rastrear.sh <correlation-id>
#      (el id sale del log del gateway, de un mensaje de error o de la cabecera X-Correlation-Id de la respuesta)
set -u

CID="${1:-}"
if [ -z "$CID" ]; then
    echo "Uso: $0 <correlation-id>" >&2
    exit 1
fi
# El id llega a consultas SQL y a grep: solo se admiten caracteres seguros.
case "$CID" in
    *[!A-Za-z0-9._-]*)
        echo "ERROR: el identificador solo puede llevar letras, números, punto, guion y guion bajo." >&2
        exit 1
        ;;
esac
# shellcheck source=demo-lib.sh
source "$(dirname "$0")/demo-lib.sh"

SERVICES="identity profiles zones inventory availability reservations rides history maintenance-orders relocation-orders analytics"
DATABASES="identity_db profiles_db zones_db inventory_db availability_db reservations_db rides_db history_db maintenance_orders_db relocation_orders_db analytics_db"

require_running urbanmove-postgres urbanmove-localstack

echo "== Correlación $CID"

echo
echo "1. Gateway (urbanmove-web)"
GATEWAY=$(docker logs urbanmove-web 2>&1 | grep -F "cid=$CID" | head -n 5)
if [ -n "$GATEWAY" ]; then printf '%s\n' "$GATEWAY" | sed 's/^/   /'; else echo "   (ninguna petición con ese id)"; fi

echo
echo "2. Logs de los servicios (primeras líneas de cada uno)"
FOUND=0
for service in $SERVICES; do
    lines=$(docker logs "urbanmove-$service" 2>&1 | grep -F "[$CID]")
    [ -z "$lines" ] && continue
    FOUND=1
    echo "   $service: $(printf '%s\n' "$lines" | wc -l) línea(s)"
    printf '%s\n' "$lines" | head -n 3 | cut -c1-200 | sed 's/^/     /'
done
[ "$FOUND" -eq 0 ] && echo "   (ningún servicio registró ese id; ¿el contenedor se recreó y perdió sus logs?)"

echo
echo "3. Eventos publicados por este flujo (outbox de cada productor)"
EVENT_IDS=()
for db in $DATABASES; do
    rows=$(sql "$db" "SELECT event_id, event_type, COALESCE(to_char(published_at, 'HH24:MI:SS'), 'SIN PUBLICAR')
                       FROM outbox_events WHERE body ->> 'correlationId' = '$CID' ORDER BY created_at" 2>/dev/null)
    [ -z "$rows" ] && continue
    while IFS= read -r row; do
        id="${row%% | *}"
        rest="${row#* | }"
        echo "   ${db%_db}: ${rest%% | *} ($id) publicado a las ${rest##* | }"
        EVENT_IDS+=("$id")
    done <<< "$rows"
done
if [ "${#EVENT_IDS[@]}" -eq 0 ]; then
    echo "   (ninguno en las outbox; si lo publica una Lambda, mira sus logs: lambda-<nombre>-<uuid>)"
fi

echo
echo "4. Quién ha procesado cada evento, y si está en raw/"
for id in "${EVENT_IDS[@]}"; do
    consumers=""
    for db in $DATABASES; do
        hit=$(sql "$db" "SELECT 1 FROM processed_events WHERE event_id = '$id'" 2>/dev/null)
        [ -n "$hit" ] && consumers="$consumers ${db%_db}"
    done
    raw=$(docker exec urbanmove-localstack awslocal s3 ls "s3://urbanmove-datalake/raw/" --recursive 2>/dev/null \
        | grep -F "$id" | awk '{print $4}' | head -n 1)
    echo "   $id"
    echo "     procesado por:${consumers:- nadie todavía}"
    echo "     raw/: ${raw:-no está (la Lambda de ingesta aún no lo ha copiado, o no está desplegada)}"
done
[ "${#EVENT_IDS[@]}" -eq 0 ] && echo "   (sin eventos que comprobar)"
