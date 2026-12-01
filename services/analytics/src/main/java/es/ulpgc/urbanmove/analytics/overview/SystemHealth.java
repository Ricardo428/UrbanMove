package es.ulpgc.urbanmove.analytics.overview;

import java.time.Instant;
import java.util.List;

/**
 * La salud técnica (docs/apis/api-analytics.md, sección 8). Si no se pueden leer las colas, deadLetterQueues y
 * failedEvents son null.
 */
public record SystemHealth(Instant generatedAt, List<ServiceStatus> services, List<QueueDepth> deadLetterQueues,
        Integer failedEvents) {

    public record ServiceStatus(String name, String status) {
    }
}
