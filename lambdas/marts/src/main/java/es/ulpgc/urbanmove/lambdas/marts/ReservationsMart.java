package es.ulpgc.urbanmove.lambdas.marts;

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
 * Mart de reservas: por día de creación, zona y tipo, cuántas se crearon y cómo terminaron (usadas, canceladas,
 * expiradas). Las pendientes y la tasa de caducidad se derivan al consultar. Agrega los hechos de
 * curated/domain=reservations.
 */
final class ReservationsMart implements Mart {

    private static final Set<String> TYPES = Set.of("BIKE", "SCOOTER", "UNKNOWN");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public String name() {
        return "reservations";
    }

    @Override
    public MartPayload build(LakeReader lake, Instant now, int lookbackDays) {
        LocalDate today = now.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate firstDay = today.minusDays(lookbackDays - 1L);
        // Las ventanas de este mart son días enteros UTC: el de hoy entra completo y se va completando.
        Instant windowFrom = firstDay.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant windowTo = today.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);

        Map<Key, int[]> counts = new TreeMap<>();
        int ignored = 0;
        for (CuratedFacts.Fact fact : CuratedFacts.read(lake, "reservations", firstDay, today)) {
            Instant createdAt = fact.instant("createdAt");
            if (createdAt.isBefore(windowFrom) || !createdAt.isBefore(windowTo)) {
                ignored++;
                continue;
            }
            String type = fact.text("vehicleType");
            if (!TYPES.contains(type)) {
                throw new IllegalStateException("Tipo de vehículo desconocido en " + fact.key() + ": " + type);
            }
            int[] cell = counts.computeIfAbsent(new Key(createdAt.atZone(ZoneOffset.UTC).toLocalDate(),
                    fact.text("zoneId"), type), k -> new int[4]);
            cell[0]++;
            switch (fact.text("outcome")) {
                case "USED" -> cell[1]++;
                case "CANCELLED" -> cell[2]++;
                case "EXPIRED" -> cell[3]++;
                case "PENDING" -> { }
                default -> throw new IllegalStateException("Reserva con outcome desconocido en " + fact.key());
            }
        }

        List<MartPayload.Row> rows = new ArrayList<>();
        for (Map.Entry<Key, int[]> cell : counts.entrySet()) {
            ObjectNode row = JSON.createObjectNode();
            row.put("day", cell.getKey().day().toString());
            row.put("zoneId", cell.getKey().zoneId());
            row.put("vehicleType", cell.getKey().vehicleType());
            row.put("created", cell.getValue()[0]);
            row.put("used", cell.getValue()[1]);
            row.put("cancelled", cell.getValue()[2]);
            row.put("expired", cell.getValue()[3]);
            rows.add(new MartPayload.Row(cell.getKey().day().atStartOfDay().toInstant(ZoneOffset.UTC), row));
        }
        // Un día con zonas y tipos de sobra no llega a 5000 filas; si pasara, MartPayload recorta lo más antiguo.
        return MartPayload.of(windowFrom, windowTo, rows, ignored, DemandMart.MAX_ROWS);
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
