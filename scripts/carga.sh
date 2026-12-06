#!/usr/bin/env bash
# Prueba de carga sin interfaz: levanta Locust en un contenedor, ataca el gateway y guarda los resultados en CSV.
# Requiere el sistema levantado (perfil apps), terraform apply y apps/web/seed.sh. Ver docs/prueba-de-carga.md.
# Uso: scripts/carga.sh [usuarios] [duración] [llegadas por segundo]   (por defecto 30 usuarios, 2m, 5/s)
# Termina con código distinto de 0 si fallan más del 1 % de las peticiones (o se supera LOAD_MAX_P95_MS).
set -eu

USERS="${1:-30}"
DURATION="${2:-2m}"
SPAWN_RATE="${3:-5}"
RESULTS_DIR="scripts/load/results"

cd "$(dirname "$0")/.."
mkdir -p "$RESULTS_DIR"

# Todo va por variables de entorno de Locust. MSYS_NO_PATHCONV: en Git Bash (Windows), incluso "-e LOCUST_CSV=/mnt/..."
# se convertiría en una ruta de Windows antes de llegar al contenedor, y los CSV acabarían fuera de results/.
MSYS_NO_PATHCONV=1 docker compose --profile load run --rm \
    -e LOCUST_HEADLESS=true \
    -e LOCUST_USERS="$USERS" \
    -e LOCUST_SPAWN_RATE="$SPAWN_RATE" \
    -e LOCUST_RUN_TIME="$DURATION" \
    -e LOCUST_CSV=/mnt/locust/results/carga \
    -e LOCUST_ONLY_SUMMARY=true \
    locust

echo "Resultados en $RESULTS_DIR (carga_stats.csv, carga_stats_history.csv, carga_failures.csv)"
