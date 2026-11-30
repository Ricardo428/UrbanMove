package es.ulpgc.urbanmove.analytics.rides;

import java.math.BigDecimal;
import java.time.Instant;

/** Una fila de PUT /marts/rides tal como llega en el JSON, antes de comprobarla. */
public record RideRowRequest(Instant bucketStart, String originZoneId, String destinationZoneId, String vehicleType,
        Integer rides, Long totalDurationMinutes, BigDecimal totalCost) {
}
