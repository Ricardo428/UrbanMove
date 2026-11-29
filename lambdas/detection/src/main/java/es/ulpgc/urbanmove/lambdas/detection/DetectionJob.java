package es.ulpgc.urbanmove.lambdas.detection;

import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.EventType;
import es.ulpgc.urbanmove.events.MaintenanceReason;
import es.ulpgc.urbanmove.events.payload.RideFinished;
import es.ulpgc.urbanmove.events.payload.VehicleBatteryLow;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Lógica de la Lambda de detección de mantenimiento (docs/adr-011-lambda-deteccion-mantenimiento.md), sin nada de
 * AWS para poder probarla con un destino en memoria.
 *
 * Por cada {@code RideFinished} cuya batería está por debajo del umbral publica un {@code VehicleBatteryLow}. El
 * evento sale solo del mensaje de origen: su {@code eventId} se calcula a partir del {@code eventId} del viaje, su
 * fecha es la del fin del viaje y hereda el {@code correlationId}. Procesar dos veces el mismo viaje produce, por
 * tanto, el mismo evento exacto, y los consumidores lo descartan por {@code eventId} (la Lambda no tiene base de
 * datos ni outbox donde apuntar lo que ya envió).
 *
 * Un mensaje que falla no detiene a los demás del lote: se devuelve su id para que SQS solo reentregue ese, y tras
 * el número de intentos configurado acabará en la dead-letter queue.
 */
public final class DetectionJob {

    /** Valor de {@code source} de los eventos que publica esta Lambda (docs/events.md). */
    static final String SOURCE = "lambda-maintenance-detection";

    /** A dónde se publica. En producción es el tópico de SNS; en las pruebas, una lista. */
    public interface EventSink {

        /** {@code type} es el nombre del evento: viaja como atributo del mensaje para los filtros de suscripción. */
        void publish(String type, String json);
    }

    /** Un mensaje de la cola: su id de SQS y su cuerpo (el JSON del evento). */
    public record Message(String id, String body) {
    }

    /** Resultado de un lote: cuántos eventos se publicaron, cuántos mensajes se dejaron pasar y los que fallaron. */
    public record Result(int published, int skipped, List<String> failedIds) {

        public String summary() {
            return "publicados=" + published + ", sin detección=" + skipped + ", con error=" + failedIds.size();
        }
    }

    private final EventSink sink;
    private final int lowBatteryThreshold;

    /**
     * @param lowBatteryThreshold porcentaje por debajo del cual hay detección; el mismo valor y la misma
     *                            comparación estricta que usa Availability al consumir el mismo viaje
     */
    public DetectionJob(EventSink sink, int lowBatteryThreshold) {
        this.sink = sink;
        this.lowBatteryThreshold = lowBatteryThreshold;
    }

    public Result run(List<Message> messages, Consumer<String> log) {
        int published = 0;
        int skipped = 0;
        List<String> failed = new ArrayList<>();
        for (Message message : messages) {
            try {
                EventEnvelope ride = EventJson.read(message.body());
                if (!EventType.RIDE_FINISHED.wireName().equals(ride.type())) {
                    // La suscripción filtra por tipo; esto solo protege de un filtro mal puesto.
                    skipped++;
                    log.accept("Mensaje " + message.id() + " ignorado: es un " + ride.type());
                    continue;
                }
                if (!ride.payload().hasNonNull("batteryLevelPercent")) {
                    // Un int que falta se leería como 0 % y abriría una orden de mantenimiento falsa.
                    throw new IllegalArgumentException(
                            "El RideFinished " + ride.eventId() + " no trae batteryLevelPercent");
                }
                RideFinished finished = ride.payloadAs(RideFinished.class);
                if (finished.batteryLevelPercent() >= lowBatteryThreshold) {
                    skipped++;
                    continue;
                }
                EventEnvelope detection = detectionFor(ride, finished);
                sink.publish(detection.type(), EventJson.write(detection));
                published++;
                log.accept("[" + detection.correlationId() + "] " + finished.vehicleId() + " con "
                        + finished.batteryLevelPercent() + " % -> " + detection.type() + " " + detection.eventId());
            } catch (RuntimeException e) {
                // No se registra el cuerpo del mensaje: puede llevar datos de usuarios.
                failed.add(message.id());
                log.accept("Mensaje " + message.id() + " no procesado: " + e.getMessage());
            }
        }
        Result result = new Result(published, skipped, List.copyOf(failed));
        log.accept(result.summary());
        return result;
    }

    private static EventEnvelope detectionFor(EventEnvelope ride, RideFinished finished) {
        VehicleBatteryLow payload = new VehicleBatteryLow(finished.vehicleId(), MaintenanceReason.BATTERY_LOW,
                finished.batteryLevelPercent(), finished.endTime());
        EventType type = EventType.of(VehicleBatteryLow.class);
        return new EventEnvelope(detectionId(ride.eventId()), finished.endTime(), SOURCE, type.wireName(),
                type.version(), ride.correlationId(), EventJson.mapper().valueToTree(payload));
    }

    /** Mismo viaje, mismo id: lo que hace inofensivo reprocesar un mensaje. */
    static UUID detectionId(UUID rideEventId) {
        return UUID.nameUUIDFromBytes(("VehicleBatteryLow:" + rideEventId).getBytes(StandardCharsets.UTF_8));
    }
}
