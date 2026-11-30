package es.ulpgc.urbanmove.analytics.reservations;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/** Una fila de mart_reservations: las reservas creadas un día en una zona con un tipo de recurso y cómo terminaron. */
public record ReservationRow(LocalDate day, String zoneId, String vehicleType, int created, int used, int cancelled,
        int expired) {

    /** Creadas que todavía no han terminado de ninguna manera. Se deriva al consultar. */
    public int pending() {
        return created - used - cancelled - expired;
    }

    /** expired / created con cuatro decimales; 0 si no hay reservas creadas. */
    public BigDecimal expiredRate() {
        if (created == 0) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(expired).divide(BigDecimal.valueOf(created), 4, RoundingMode.HALF_UP)
                .stripTrailingZeros();
    }
}
