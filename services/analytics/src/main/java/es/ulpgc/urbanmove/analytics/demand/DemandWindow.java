package es.ulpgc.urbanmove.analytics.demand;

import java.time.Duration;
import java.time.Instant;

/**
 * La ventana que se suma de verdad cuando alguien pide "los últimos N minutos". mart_demand guarda franjas de 15
 * minutos, así que la ventana siempre empieza y acaba en un límite de franja: acaba al final de la franja en curso y
 * dura N minutos redondeados hacia arriba a un múltiplo de 15.
 */
record DemandWindow(Instant start, Instant end) {

    static final int BUCKET_MINUTES = 15;
    static final int MIN_MINUTES = 15;
    static final int MAX_MINUTES = 180;

    static DemandWindow of(Instant now, int windowMinutes) {
        if (windowMinutes < MIN_MINUTES || windowMinutes > MAX_MINUTES) {
            throw new IllegalArgumentException("windowMinutes debe estar entre " + MIN_MINUTES + " y " + MAX_MINUTES);
        }
        int minutes = (windowMinutes + BUCKET_MINUTES - 1) / BUCKET_MINUTES * BUCKET_MINUTES;
        long bucketSeconds = Duration.ofMinutes(BUCKET_MINUTES).toSeconds();
        long currentBucketStart = Math.floorDiv(now.getEpochSecond(), bucketSeconds) * bucketSeconds;
        Instant end = Instant.ofEpochSecond(currentBucketStart + bucketSeconds);
        return new DemandWindow(end.minus(Duration.ofMinutes(minutes)), end);
    }
}
