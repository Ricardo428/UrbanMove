package es.ulpgc.urbanmove.analytics.reservations;

import java.time.LocalDate;

/** Una fila de PUT /marts/reservations tal como llega en el JSON, antes de comprobarla. */
public record ReservationRowRequest(LocalDate day, String zoneId, String vehicleType, Integer created, Integer used,
        Integer cancelled, Integer expired) {
}
