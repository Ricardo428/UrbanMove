package es.ulpgc.urbanmove.analytics.maintenance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/** Una fila de mart_maintenance: lo ocurrido un día con un motivo de mantenimiento. */
public record MaintenanceRow(LocalDate day, String reason, int detected, int withdrawn, int returned,
        int returnedTimed, long outOfServiceMinutes) {

    /**
     * Horas medias fuera de servicio, con un decimal, de las reincorporaciones con duración conocida; null si ninguna
     * la tiene. Se deriva al consultar.
     */
    public BigDecimal avgHoursOutOfService() {
        if (returnedTimed == 0) {
            return null;
        }
        return BigDecimal.valueOf(outOfServiceMinutes)
                .divide(BigDecimal.valueOf(returnedTimed).multiply(BigDecimal.valueOf(60)), 1, RoundingMode.HALF_UP);
    }
}
