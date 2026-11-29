package es.ulpgc.urbanmove.lambdas.detection;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.SQSBatchResponse;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import java.util.List;

/**
 * Punto de entrada de la Lambda. Lambda lee la cola {@code urbanmove-maintenance-detection} (event source mapping de
 * Terraform), a la que la suscripción de SNS solo manda los {@code RideFinished}, y le entrega los mensajes en
 * lotes de hasta 10.
 *
 * Responde con los mensajes que fallaron (respuesta parcial de lote, {@code ReportBatchItemFailures}): SQS borra
 * los que salieron bien y solo reentrega los fallidos.
 */
public class DetectionHandler implements RequestHandler<SQSEvent, SQSBatchResponse> {

    static final int DEFAULT_LOW_BATTERY_THRESHOLD = 20;

    // Se crea una vez por contenedor y se reutiliza entre invocaciones: abrir el cliente de SNS es lo más lento.
    private static DetectionJob shared;

    private final DetectionJob job;

    /** Lo usa Lambda. */
    public DetectionHandler() {
        this(sharedJob());
    }

    DetectionHandler(DetectionJob job) {
        this.job = job;
    }

    private static synchronized DetectionJob sharedJob() {
        if (shared == null) {
            shared = new DetectionJob(SnsEventSink.fromEnvironment(),
                    lowBatteryThreshold(System.getenv("LOW_BATTERY_THRESHOLD")));
        }
        return shared;
    }

    /** Vacío o ausente = el valor por defecto, el mismo que Availability. Un valor que no es un porcentaje falla. */
    static int lowBatteryThreshold(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_LOW_BATTERY_THRESHOLD;
        }
        try {
            int threshold = Integer.parseInt(value.trim());
            if (threshold >= 0 && threshold <= 100) {
                return threshold;
            }
        } catch (NumberFormatException e) {
            // se informa abajo, con el mismo mensaje
        }
        throw new IllegalStateException("LOW_BATTERY_THRESHOLD debe ser un porcentaje entre 0 y 100: " + value);
    }

    @Override
    public SQSBatchResponse handleRequest(SQSEvent event, Context context) {
        List<DetectionJob.Message> messages = event.getRecords().stream()
                .map(record -> new DetectionJob.Message(record.getMessageId(), record.getBody()))
                .toList();
        DetectionJob.Result result = job.run(messages, message -> context.getLogger().log(message + "\n"));
        return new SQSBatchResponse(result.failedIds().stream()
                .map(SQSBatchResponse.BatchItemFailure::new)
                .toList());
    }
}
