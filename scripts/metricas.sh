#!/usr/bin/env bash
# Instantánea de métricas del sistema (sección 10 del enunciado): eventos enviados y consumidos, colas y DLQ,
# estado de los recursos, órdenes y última actualización de cada data mart. Solo lee: no cambia nada.
# Los mismos datos, en vivo, están en el dashboard (http://localhost:8080/dashboard.html).
#
# Uso: scripts/metricas.sh
set -u

# shellcheck source=demo-lib.sh
source "$(dirname "$0")/demo-lib.sh"

require_running urbanmove-postgres urbanmove-localstack

# Servicios con outbox (publican eventos) y con processed_events (los consumen).
PRODUCERS="identity profiles inventory availability reservations rides maintenance_orders relocation_orders"
CONSUMERS="availability reservations history identity maintenance_orders relocation_orders"
CONSUMER_QUEUES="availability history identity reservations datalake-ingest maintenance-orders relocation-orders maintenance-detection"

echo "== Eventos enviados (outbox, por servicio y tipo)"
echo "   servicio | tipo | publicados | pendientes"
for service in $PRODUCERS; do
    sql "${service}_db" "SELECT '$service', event_type, count(published_at), count(*) - count(published_at)
                           FROM outbox_events GROUP BY event_type ORDER BY event_type" 2>/dev/null | sed 's/^/   /'
done

echo
echo "== Eventos consumidos (processed_events, por servicio y tipo)"
echo "   servicio | tipo | procesados"
for service in $CONSUMERS; do
    sql "${service}_db" "SELECT '$service', event_type, count(*) FROM processed_events
                           GROUP BY event_type ORDER BY event_type" 2>/dev/null | sed 's/^/   /'
done

echo
echo "== Colas SQS (mensajes esperando) y sus DLQ"
echo "   cola | esperando | en su DLQ"
for queue in $CONSUMER_QUEUES; do
    echo "   $queue | $(queue_size "$queue") | $(queue_size "$queue-dlq")"
done

echo
echo "== Flota por estado (availability)"
sql availability_db "SELECT status, count(*) FROM vehicle_state GROUP BY status ORDER BY status" | sed 's/^/   /'

echo
echo "== Órdenes por estado"
sql maintenance_orders_db "SELECT 'mantenimiento', status, count(*) FROM maintenance_orders GROUP BY status ORDER BY status" 2>/dev/null | sed 's/^/   /'
sql relocation_orders_db "SELECT 'recolocacion', status, count(*) FROM relocation_orders GROUP BY status ORDER BY status" | sed 's/^/   /'

echo
echo "== Data marts (última actualización)"
sql analytics_db "SELECT mart, refreshed_at FROM mart_refresh ORDER BY mart" | sed 's/^/   /'
