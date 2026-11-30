package es.ulpgc.urbanmove.analytics.maintenance;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Valida el cuerpo de PUT /marts/maintenance y lo convierte en filas. Lanza IllegalArgumentException con el mensaje
 * que va al cliente en un 400. No escribe nada: si algo falla, la ventana anterior queda intacta.
 *
 * Las ventanas de este mart son días enteros UTC (de las 00:00 a las 00:00): cada fila es un día.
 */
final class MaintenanceWriteValidator {

    static final int MAX_ROWS = 5000;
    /** UNKNOWN: reincorporaciones cuya retirada no aparece en el lago. */
    static final Set<String> REASONS = Set.of("BATTERY_LOW", "FAULT", "USAGE", "UNKNOWN");

    private MaintenanceWriteValidator() {
    }

    static List<MaintenanceRow> validate(Instant windowFrom, Instant windowTo, Instant dataUpTo,
            List<MaintenanceRowRequest> rows) {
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
        List<MaintenanceRow> valid = new ArrayList<>(rows.size());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            MaintenanceRowRequest row = rows.get(i);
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
            if (row.reason() == null || !REASONS.contains(row.reason())) {
                throw new IllegalArgumentException(at + ": reason debe ser BATTERY_LOW, FAULT, USAGE o UNKNOWN");
            }
            if (row.detected() == null || row.withdrawn() == null || row.returned() == null
                    || row.returnedTimed() == null || row.outOfServiceMinutes() == null) {
                throw new IllegalArgumentException(
                        at + ": faltan detected, withdrawn, returned, returnedTimed y outOfServiceMinutes");
            }
            if (row.detected() < 0 || row.withdrawn() < 0 || row.returned() < 0 || row.returnedTimed() < 0
                    || row.outOfServiceMinutes() < 0) {
                throw new IllegalArgumentException(at + ": las cuentas y los minutos no pueden ser negativos");
            }
            if (row.returnedTimed() > row.returned()) {
                throw new IllegalArgumentException(at + ": returnedTimed no puede superar returned");
            }
            if (row.returnedTimed() == 0 && row.outOfServiceMinutes() != 0) {
                throw new IllegalArgumentException(at + ": outOfServiceMinutes debe ser 0 si returnedTimed es 0");
            }
            if (!seen.add(row.day() + "|" + row.reason())) {
                throw new IllegalArgumentException(at + ": repite el día y el motivo de otra fila");
            }
            valid.add(new MaintenanceRow(row.day(), row.reason(), row.detected(), row.withdrawn(), row.returned(),
                    row.returnedTimed(), row.outOfServiceMinutes()));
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
