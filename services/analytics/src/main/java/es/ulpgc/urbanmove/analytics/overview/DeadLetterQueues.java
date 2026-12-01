package es.ulpgc.urbanmove.analytics.overview;

import java.util.List;

/** Cuántos mensajes hay en cada dead-letter queue (las colas *-dlq). */
public interface DeadLetterQueues {

    /** Una entrada por cola, ordenadas por nombre. Lanza DeadLetterQueuesUnavailableException si no se pueden leer. */
    List<QueueDepth> depths();

    /** No se pudo hablar con SQS. */
    class DeadLetterQueuesUnavailableException extends RuntimeException {

        public DeadLetterQueuesUnavailableException(Throwable cause) {
            super("No se pueden leer las dead-letter queues: " + cause.getMessage(), cause);
        }
    }
}
