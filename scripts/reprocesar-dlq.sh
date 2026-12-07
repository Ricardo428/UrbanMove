#!/usr/bin/env bash
# Reproceso de una dead-letter queue (sección 15 del enunciado, extra): devuelve los mensajes de
# urbanmove-<cola>-dlq a urbanmove-<cola> con la operación nativa de SQS "message move task", para que su
# consumidor los vuelva a intentar. Es seguro repetirlo: los consumidores son idempotentes (processed_events),
# así que un evento que ya se procesó no repite su efecto. Si el consumidor sigue fallando, tras 3 intentos
# el mensaje vuelve a la DLQ.
#
# Uso: scripts/reprocesar-dlq.sh              lista las colas y cuántos mensajes tiene cada DLQ
#      scripts/reprocesar-dlq.sh <cola>       reprocesa la DLQ de esa cola (por ejemplo: history)
set -u

REGION="${AWS_REGION:-us-east-1}"
ACCOUNT="000000000000"
# AWSCLI se puede cambiar para apuntar a otro endpoint (las pruebas del script lo usan); por defecto, el awslocal
# del contenedor de LocalStack, igual que el resto de scripts.
AWSCLI="${AWSCLI:-docker exec urbanmove-localstack awslocal}"
QUEUES="availability history identity reservations datalake-ingest maintenance-orders relocation-orders maintenance-detection"

# shellcheck disable=SC2086 # AWSCLI es un comando con argumentos
aws() { $AWSCLI "$@"; }

dlq_size() {
    aws sqs get-queue-attributes --queue-url "http://localhost:4566/$ACCOUNT/urbanmove-$1-dlq" \
        --attribute-names ApproximateNumberOfMessages \
        --query Attributes.ApproximateNumberOfMessages --output text 2>/dev/null
}

if [ "$AWSCLI" = "docker exec urbanmove-localstack awslocal" ] \
    && [ "$(docker inspect -f '{{.State.Running}}' urbanmove-localstack 2>/dev/null)" != "true" ]; then
    echo "ERROR: urbanmove-localstack no está en marcha. Levanta el sistema (README, paso 5) y vuelve a ejecutar." >&2
    exit 1
fi

if [ $# -eq 0 ]; then
    echo "Mensajes en cada dead-letter queue:"
    for queue in $QUEUES; do
        printf '  %-22s %s\n' "$queue" "$(dlq_size "$queue")"
    done
    echo
    echo "Para reprocesar una: $0 <cola>"
    exit 0
fi

QUEUE="$1"
case " $QUEUES " in
    *" $QUEUE "*) ;;
    *)
        echo "ERROR: cola desconocida '$QUEUE'. Colas: $QUEUES" >&2
        exit 1
        ;;
esac

BEFORE=$(dlq_size "$QUEUE")
if ! [ "${BEFORE:-}" -ge 0 ] 2>/dev/null; then
    echo "ERROR: no se pudo leer urbanmove-$QUEUE-dlq (¿existe la infraestructura de Terraform?)" >&2
    exit 1
fi
if [ "$BEFORE" -eq 0 ]; then
    echo "urbanmove-$QUEUE-dlq está vacía: no hay nada que reprocesar."
    exit 0
fi

SOURCE="arn:aws:sqs:$REGION:$ACCOUNT:urbanmove-$QUEUE-dlq"
DESTINATION="arn:aws:sqs:$REGION:$ACCOUNT:urbanmove-$QUEUE"
echo "Reprocesando $BEFORE mensaje(s): urbanmove-$QUEUE-dlq -> urbanmove-$QUEUE"
if ! aws sqs start-message-move-task --source-arn "$SOURCE" --destination-arn "$DESTINATION" >/dev/null; then
    echo "ERROR: SQS no aceptó la tarea de reproceso." >&2
    exit 1
fi

STATUS=""
for _ in $(seq 1 60); do
    STATUS=$(aws sqs list-message-move-tasks --source-arn "$SOURCE" --max-results 1 \
        --query 'Results[0].Status' --output text 2>/dev/null)
    case "$STATUS" in COMPLETED | FAILED | CANCELLED) break ;; esac
    sleep 1
done

AFTER=$(dlq_size "$QUEUE")
echo "Tarea: ${STATUS:-desconocida}. En la DLQ quedan ${AFTER:-?} mensaje(s)."
echo "Si el consumidor los procesa bien, scripts/metricas.sh los mostrará en 'consumidos'; si siguen fallando, volverán a la DLQ."
[ "$STATUS" = "COMPLETED" ]
