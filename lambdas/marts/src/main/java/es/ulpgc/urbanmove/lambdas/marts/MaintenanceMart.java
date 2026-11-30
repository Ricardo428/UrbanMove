package es.ulpgc.urbanmove.lambdas.marts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Mart de mantenimiento: por día y motivo, detecciones de batería baja, retiradas y reincorporaciones, y los minutos
 * fuera de servicio de las reincorporaciones cuya retirada se conoce (con cuántas es, para que la media de horas se
 * calcule al consultar sin que las que no tienen duración la falseen). Agrega los hechos de curated/domain=maintenance.
 */
final class MaintenanceMart implements Mart {

    private static final Set<String> REASONS = Set.of("BATTERY_LOW", "FAULT", "USAGE", "UNKNOWN");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public String name() {
        return "maintenance";
    }

    @Override
    public MartPayload build(LakeReader lake, Instant now, int lookbackDays) {
        LocalDate today = now.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate firstDay = today.minusDays(lookbackDays - 1L);
        // Ventanas de días enteros UTC: el de hoy entra completo y se va completando.
        Instant windowFrom = firstDay.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant windowTo = today.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);

        Map<Key, Totals> totals = new TreeMap<>();
        int ignored = 0;
        for (CuratedFacts.Fact fact : CuratedFacts.read(lake, "maintenance", firstDay, today)) {
            Instant at = fact.instant("at");
            if (at.isBefore(windowFrom) || !at.isBefore(windowTo)) {
                ignored++;
                continue;
            }
            String reason = fact.text("reason");
            if (!REASONS.contains(reason)) {
                throw new IllegalStateException("Motivo desconocido en " + fact.key() + ": " + reason);
            }
            Totals sum = totals.computeIfAbsent(new Key(at.atZone(ZoneOffset.UTC).toLocalDate(), reason),
                    k -> new Totals());
            switch (fact.text("kind")) {
                case "DETECTED" -> sum.detected++;
                case "WITHDRAWN" -> sum.withdrawn++;
                case "RETURNED" -> {
                    sum.returned++;
                    JsonNode minutes = fact.json().get("outOfServiceMinutes");
                    if (minutes != null && !minutes.isNull()) {
                        long value = fact.integer("outOfServiceMinutes");
                        if (value < 0) {
                            throw new IllegalStateException("Minutos fuera de servicio negativos en " + fact.key());
                        }
                        sum.returnedTimed++;
                        sum.outOfServiceMinutes += value;
                    }
                }
                default -> throw new IllegalStateException("Hecho de mantenimiento con kind desconocido en " + fact.key());
            }
        }

        List<MartPayload.Row> rows = new ArrayList<>();
        for (Map.Entry<Key, Totals> entry : totals.entrySet()) {
            ObjectNode row = JSON.createObjectNode();
            row.put("day", entry.getKey().day().toString());
            row.put("reason", entry.getKey().reason());
            row.put("detected", entry.getValue().detected);
            row.put("withdrawn", entry.getValue().withdrawn);
            row.put("returned", entry.getValue().returned);
            row.put("returnedTimed", entry.getValue().returnedTimed);
            row.put("outOfServiceMinutes", entry.getValue().outOfServiceMinutes);
            rows.add(new MartPayload.Row(entry.getKey().day().atStartOfDay().toInstant(ZoneOffset.UTC), row));
        }
        return MartPayload.of(windowFrom, windowTo, rows, ignored, DemandMart.MAX_ROWS);
    }

    private static final class Totals {
        int detected;
        int withdrawn;
        int returned;
        int returnedTimed;
        long outOfServiceMinutes;
    }

    private record Key(LocalDate day, String reason) implements Comparable<Key> {

        @Override
        public int compareTo(Key other) {
            int byDay = day.compareTo(other.day);
            return byDay != 0 ? byDay : reason.compareTo(other.reason);
        }
    }
}
