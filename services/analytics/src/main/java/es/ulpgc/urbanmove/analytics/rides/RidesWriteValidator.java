package es.ulpgc.urbanmove.analytics.rides;

import es.ulpgc.urbanmove.analytics.demand.VehicleTypes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Valida el cuerpo de PUT /marts/rides y lo convierte en filas. Lanza IllegalArgumentException con el mensaje que va
 * al cliente en un 400. No escribe nada: si algo falla, la ventana anterior queda intacta.
 */
final class RidesWriteValidator {

    static final int MAX_ROWS = 5000;
    /** Las franjas de este mart son horas. */
    static final long BUCKET_SECONDS = Duration.ofHours(1).toSeconds();
    /** Los costes de rides tienen dos decimales y la columna también. */
    private static final int MAX_COST_SCALE = 2;

    private RidesWriteValidator() {
    }

    static List<RideRow> validate(Instant windowFrom, Instant windowTo, Instant dataUpTo, List<RideRowRequest> rows) {
        if (windowFrom == null || windowTo == null) {
            throw new IllegalArgumentException("Faltan windowFrom y windowTo");
        }
        if (!windowFrom.isBefore(windowTo)) {
            throw new IllegalArgumentException("windowFrom debe ser anterior a windowTo");
        }
        if (dataUpTo == null) {
            throw new IllegalArgumentException("Falta dataUpTo");
        }
        if (rows == null) {
            throw new IllegalArgumentException("Falta rows (puede ir vacío)");
        }
        if (rows.size() > MAX_ROWS) {
            throw new IllegalArgumentException("Una petición lleva como mucho " + MAX_ROWS + " filas");
        }
        List<RideRow> valid = new ArrayList<>(rows.size());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            RideRowRequest row = rows.get(i);
            String at = "rows[" + i + "]";
            if (row == null) {
                throw new IllegalArgumentException(at + " está vacía");
            }
            if (row.bucketStart() == null) {
                throw new IllegalArgumentException(at + ": falta bucketStart");
            }
            if (row.bucketStart().getNano() != 0 || row.bucketStart().getEpochSecond() % BUCKET_SECONDS != 0) {
                throw new IllegalArgumentException(at + ": bucketStart debe caer en un límite de hora");
            }
            if (row.bucketStart().isBefore(windowFrom) || !row.bucketStart().isBefore(windowTo)) {
                throw new IllegalArgumentException(at + ": bucketStart está fuera de la ventana");
            }
            requireZone(row.originZoneId(), at, "originZoneId");
            requireZone(row.destinationZoneId(), at, "destinationZoneId");
            if (row.vehicleType() == null || !VehicleTypes.STORABLE.contains(row.vehicleType())) {
                throw new IllegalArgumentException(at + ": vehicleType debe ser BIKE, SCOOTER o UNKNOWN");
            }
            if (row.rides() == null || row.totalDurationMinutes() == null || row.totalCost() == null) {
                throw new IllegalArgumentException(at + ": faltan rides, totalDurationMinutes y totalCost");
            }
            if (row.rides() < 0 || row.totalDurationMinutes() < 0 || row.totalCost().signum() < 0) {
                throw new IllegalArgumentException(at + ": las cuentas, la duración y el coste no pueden ser negativos");
            }
            if (row.totalCost().stripTrailingZeros().scale() > MAX_COST_SCALE) {
                throw new IllegalArgumentException(at + ": totalCost admite como mucho " + MAX_COST_SCALE + " decimales");
            }
            if (!seen.add(row.bucketStart() + "|" + row.originZoneId() + "|" + row.destinationZoneId() + "|"
                    + row.vehicleType())) {
                throw new IllegalArgumentException(
                        at + ": repite la franja, las zonas y el tipo de otra fila");
            }
            valid.add(new RideRow(row.bucketStart(), row.originZoneId(), row.destinationZoneId(), row.vehicleType(),
                    row.rides(), row.totalDurationMinutes(), row.totalCost()));
        }
        return valid;
    }

    private static void requireZone(String zone, String at, String field) {
        if (zone == null || zone.isBlank() || zone.length() > 64) {
            throw new IllegalArgumentException(at + ": " + field + " es obligatorio (máximo 64 caracteres)");
        }
    }
}
