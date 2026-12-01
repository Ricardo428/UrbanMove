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
 * Mart de operaciones (recolocación): por día, zona y tipo de recurso, zonas con demanda no atendida detectadas,
 * órdenes creadas y completadas, y los minutos que tardaron las completadas cuya creación se conoce (con cuántas es,
 * para que el retraso medio se calcule al consultar sin que las que no tienen retraso lo falseen). Agrega los hechos
 * de curated/domain=operations.
 */
final class OperationsMart implements Mart {

    private static final Set<String> TYPES = Set.of("BIKE", "SCOOTER", "UNKNOWN");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public String name() {
        return "operations";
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
        for (CuratedFacts.Fact fact : CuratedFacts.read(lake, "operations", firstDay, today)) {
            Instant at = fact.instant("at");
            if (at.isBefore(windowFrom) || !at.isBefore(windowTo)) {
                ignored++;
                continue;
            }
            String zoneId = fact.text("zoneId");
            String type = fact.text("vehicleType");
            if (!TYPES.contains(type)) {
                throw new IllegalStateException("Tipo de recurso desconocido en " + fact.key() + ": " + type);
            }
            Totals sum = totals.computeIfAbsent(new Key(at.atZone(ZoneOffset.UTC).toLocalDate(), zoneId, type),
                    k -> new Totals());
            switch (fact.text("kind")) {
                case "HOTSPOT" -> sum.hotspots++;
                case "CREATED" -> sum.ordersCreated++;
                case "COMPLETED" -> {
                    sum.ordersCompleted++;
                    JsonNode minutes = fact.json().get("delayMinutes");
                    if (minutes != null && !minutes.isNull()) {
                        long value = fact.integer("delayMinutes");
                        if (value < 0) {
                            throw new IllegalStateException("Retraso negativo en " + fact.key());
                        }
                        sum.completedTimed++;
                        sum.delayMinutes += value;
                    }
                }
                default -> throw new IllegalStateException("Hecho de operaciones con kind desconocido en " + fact.key());
            }
        }

        List<MartPayload.Row> rows = new ArrayList<>();
        for (Map.Entry<Key, Totals> entry : totals.entrySet()) {
            Key key = entry.getKey();
            Totals sum = entry.getValue();
            ObjectNode row = JSON.createObjectNode();
            row.put("day", key.day().toString());
            row.put("zoneId", key.zoneId());
            row.put("vehicleType", key.vehicleType());
            row.put("hotspots", sum.hotspots);
            row.put("ordersCreated", sum.ordersCreated);
            row.put("ordersCompleted", sum.ordersCompleted);
            row.put("completedTimed", sum.completedTimed);
            row.put("delayMinutes", sum.delayMinutes);
            rows.add(new MartPayload.Row(key.day().atStartOfDay().toInstant(ZoneOffset.UTC), row));
        }
        return MartPayload.of(windowFrom, windowTo, rows, ignored, DemandMart.MAX_ROWS);
    }

    private static final class Totals {
        int hotspots;
        int ordersCreated;
        int ordersCompleted;
        int completedTimed;
        long delayMinutes;
    }

    private record Key(LocalDate day, String zoneId, String vehicleType) implements Comparable<Key> {

        @Override
        public int compareTo(Key other) {
            int byDay = day.compareTo(other.day);
            if (byDay != 0) {
                return byDay;
            }
            int byZone = zoneId.compareTo(other.zoneId);
            return byZone != 0 ? byZone : vehicleType.compareTo(other.vehicleType);
        }
    }
}
