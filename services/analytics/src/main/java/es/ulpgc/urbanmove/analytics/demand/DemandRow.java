package es.ulpgc.urbanmove.analytics.demand;

import java.time.Instant;

/** Una fila de mart_demand: las peticiones de una zona y un tipo en una franja de 15 minutos. */
public record DemandRow(Instant bucketStart, String zoneId, String vehicleType, int reservations,
        int ridesWithoutReservation) {

    public int requests() {
        return reservations + ridesWithoutReservation;
    }
}
