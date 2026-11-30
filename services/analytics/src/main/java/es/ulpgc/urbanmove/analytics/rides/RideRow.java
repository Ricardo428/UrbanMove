package es.ulpgc.urbanmove.analytics.rides;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

/** Una fila de mart_rides: los viajes terminados en una hora entre dos zonas con un tipo de vehículo. */
public record RideRow(Instant bucketStart, String originZoneId, String destinationZoneId, String vehicleType, int rides,
        long totalDurationMinutes, BigDecimal totalCost) {

    /** Duración media en minutos con un decimal; 0 si no hay viajes. Se deriva al consultar, no se guarda. */
    public BigDecimal avgDurationMinutes() {
        if (rides == 0) {
            return BigDecimal.ZERO.setScale(1);
        }
        return BigDecimal.valueOf(totalDurationMinutes).divide(BigDecimal.valueOf(rides), 1, RoundingMode.HALF_UP);
    }
}
