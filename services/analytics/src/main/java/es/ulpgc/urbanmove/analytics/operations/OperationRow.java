package es.ulpgc.urbanmove.analytics.operations;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/** Una fila de mart_operations: la recolocación de un día en una zona y para un tipo de recurso. */
public record OperationRow(LocalDate day, String zoneId, String vehicleType, int hotspots, int ordersCreated,
        int ordersCompleted, int completedTimed, long delayMinutes) {

    /**
     * Minutos medios entre crear y completar una orden, con un decimal, de las completadas con la creación conocida;
     * null si ninguna la tiene. Se deriva al consultar.
     */
    public BigDecimal avgDelayMinutes() {
        if (completedTimed == 0) {
            return null;
        }
        return BigDecimal.valueOf(delayMinutes).divide(BigDecimal.valueOf(completedTimed), 1, RoundingMode.HALF_UP);
    }
}
