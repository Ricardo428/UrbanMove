package es.ulpgc.urbanmove.analytics.operations;

import es.ulpgc.urbanmove.analytics.demand.VehicleTypes;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Valida el cuerpo de PUT /marts/operations y lo convierte en filas. Lanza IllegalArgumentException con el mensaje que
 * va al cliente en un 400. No escribe nada: si algo falla, la ventana anterior queda intacta.
 *
 * Las ventanas de este mart son días enteros UTC (de las 00:00 a las 00:00): cada fila es un día.
 */
final class OperationsWriteValidator {

    static final int MAX_ROWS = 5000;

    private OperationsWriteValidator() {
    }

    static List<OperationRow> validate(Instant windowFrom, Instant windowTo, Instant dataUpTo,
            List<OperationRowRequest> rows) {
        if (windowFrom == null || windowTo == null) {
            throw new IllegalArgumentException("Faltan windowFrom y windowTo");
        }
        if (!windowFrom.isBefore(windowTo)) {
            throw new IllegalArgumentException("windowFrom debe ser anterior a windowTo");
        }
        if (!isMidnight(windowFrom) || !isMidnight(windowTo)) {
            throw new IllegalArgumentException("windowFrom y windowTo deben ser las 00:00 UTC de un día: el mart es diario");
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
        LocalDate firstDay = date(windowFrom);
        LocalDate endDay = date(windowTo);
        List<OperationRow> valid = new ArrayList<>(rows.size());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            OperationRowRequest row = rows.get(i);
            String at = "rows[" + i + "]";
            if (row == null) {
                throw new IllegalArgumentException(at + " está vacía");
            }
            if (row.day() == null) {
                throw new IllegalArgumentException(at + ": falta day");
            }
            if (row.day().isBefore(firstDay) || !row.day().isBefore(endDay)) {
                throw new IllegalArgumentException(at + ": day está fuera de la ventana");
            }
            if (row.zoneId() == null || row.zoneId().isBlank() || row.zoneId().length() > 64) {
                throw new IllegalArgumentException(at + ": zoneId es obligatorio (máximo 64 caracteres)");
            }
            if (row.vehicleType() == null || !VehicleTypes.STORABLE.contains(row.vehicleType())) {
                throw new IllegalArgumentException(at + ": vehicleType debe ser BIKE, SCOOTER o UNKNOWN");
            }
            if (row.hotspots() == null || row.ordersCreated() == null || row.ordersCompleted() == null
                    || row.completedTimed() == null || row.delayMinutes() == null) {
                throw new IllegalArgumentException(
                        at + ": faltan hotspots, ordersCreated, ordersCompleted, completedTimed y delayMinutes");
            }
            if (row.hotspots() < 0 || row.ordersCreated() < 0 || row.ordersCompleted() < 0 || row.completedTimed() < 0
                    || row.delayMinutes() < 0) {
                throw new IllegalArgumentException(at + ": las cuentas y los minutos no pueden ser negativos");
            }
            if (row.completedTimed() > row.ordersCompleted()) {
                throw new IllegalArgumentException(at + ": completedTimed no puede superar ordersCompleted");
            }
            if (row.completedTimed() == 0 && row.delayMinutes() != 0) {
                throw new IllegalArgumentException(at + ": delayMinutes debe ser 0 si completedTimed es 0");
            }
            if (!seen.add(row.day() + "|" + row.zoneId() + "|" + row.vehicleType())) {
                throw new IllegalArgumentException(at + ": repite el día, la zona y el tipo de otra fila");
            }
            valid.add(new OperationRow(row.day(), row.zoneId(), row.vehicleType(), row.hotspots(),
                    row.ordersCreated(), row.ordersCompleted(), row.completedTimed(), row.delayMinutes()));
        }
        return valid;
    }

    static LocalDate date(Instant midnight) {
        return midnight.atZone(ZoneOffset.UTC).toLocalDate();
    }

    private static boolean isMidnight(Instant instant) {
        return instant.getNano() == 0 && instant.getEpochSecond() % 86_400L == 0;
    }
}
