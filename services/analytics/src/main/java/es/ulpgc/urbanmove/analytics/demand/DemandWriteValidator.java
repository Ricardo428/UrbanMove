package es.ulpgc.urbanmove.analytics.demand;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Valida el cuerpo de PUT /marts/demand y lo convierte en filas. Lanza IllegalArgumentException con el mensaje que
 * va al cliente en un 400. No escribe nada: si algo falla, la ventana anterior queda intacta.
 */
final class DemandWriteValidator {

    static final int MAX_ROWS = 5000;

    private static final long BUCKET_SECONDS = Duration.ofMinutes(DemandWindow.BUCKET_MINUTES).toSeconds();

    private DemandWriteValidator() {
    }

    static List<DemandRow> validate(Instant windowFrom, Instant windowTo, Instant dataUpTo, List<DemandRowRequest> rows) {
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
        List<DemandRow> valid = new ArrayList<>(rows.size());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            DemandRowRequest row = rows.get(i);
            String at = "rows[" + i + "]";
            if (row == null) {
                throw new IllegalArgumentException(at + " está vacía");
            }
            if (row.bucketStart() == null) {
                throw new IllegalArgumentException(at + ": falta bucketStart");
            }
            if (row.bucketStart().getNano() != 0 || row.bucketStart().getEpochSecond() % BUCKET_SECONDS != 0) {
                throw new IllegalArgumentException(
                        at + ": bucketStart debe caer en un límite de " + DemandWindow.BUCKET_MINUTES + " minutos");
            }
            if (row.bucketStart().isBefore(windowFrom) || !row.bucketStart().isBefore(windowTo)) {
                throw new IllegalArgumentException(at + ": bucketStart está fuera de la ventana");
            }
            if (row.zoneId() == null || row.zoneId().isBlank() || row.zoneId().length() > 64) {
                throw new IllegalArgumentException(at + ": zoneId es obligatorio (máximo 64 caracteres)");
            }
            if (row.vehicleType() == null || !VehicleTypes.STORABLE.contains(row.vehicleType())) {
                throw new IllegalArgumentException(at + ": vehicleType debe ser BIKE, SCOOTER o UNKNOWN");
            }
            if (row.reservations() == null || row.ridesWithoutReservation() == null) {
                throw new IllegalArgumentException(at + ": faltan reservations y ridesWithoutReservation");
            }
            if (row.reservations() < 0 || row.ridesWithoutReservation() < 0) {
                throw new IllegalArgumentException(at + ": las cuentas no pueden ser negativas");
            }
            if (!seen.add(row.bucketStart() + "|" + row.zoneId() + "|" + row.vehicleType())) {
                throw new IllegalArgumentException(
                        at + ": repite la franja, la zona y el tipo de otra fila");
            }
            valid.add(new DemandRow(row.bucketStart(), row.zoneId(), row.vehicleType(), row.reservations(),
                    row.ridesWithoutReservation()));
        }
        return valid;
    }
}
