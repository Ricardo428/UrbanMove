package es.ulpgc.urbanmove.analytics.demand;

import java.time.Instant;

/** Una fila de PUT /marts/demand tal como llega en el JSON, antes de comprobarla. */
public record DemandRowRequest(Instant bucketStart, String zoneId, String vehicleType, Integer reservations,
        Integer ridesWithoutReservation) {
}
