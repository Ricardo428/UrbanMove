package es.ulpgc.urbanmove.lambdas.marts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Mart de viajes: viajes terminados por hora de fin, zona de origen, zona de destino y tipo de vehículo, con la suma
 * de duraciones y de costes (la media se calcula al consultar). Agrega los hechos de curated/domain=rides.
 */
final class RidesMart implements Mart {

    static final int MAX_ROWS = 5000;

    private static final Set<String> TYPES = Set.of("BIKE", "SCOOTER", "UNKNOWN");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public String name() {
        return "rides";
    }

    @Override
    public MartPayload build(LakeReader lake, Instant now, int lookbackDays) {
        LocalDate today = now.atZone(ZoneOffset.UTC).toLocalDate();
        Instant windowFrom = today.minusDays(lookbackDays - 1L).atStartOfDay().toInstant(ZoneOffset.UTC);
        // La hora en curso entra entera: se sustituye en cada ejecución, así que se va completando.
        Instant windowTo = hourStart(now).plus(Duration.ofHours(1));

        Map<Key, Totals> totals = new TreeMap<>();
        int ignored = 0;
        for (CuratedFacts.Fact fact : CuratedFacts.read(lake, "rides", windowFrom.atZone(ZoneOffset.UTC).toLocalDate(),
                today)) {
            Instant endTime = fact.instant("endTime");
            if (endTime.isBefore(windowFrom) || !endTime.isBefore(windowTo)) {
                ignored++;
                continue;
            }
            String type = fact.text("vehicleType");
            if (!TYPES.contains(type)) {
                throw new IllegalStateException("Tipo de vehículo desconocido en " + fact.key() + ": " + type);
            }
            int duration = fact.integer("durationMinutes");
            BigDecimal cost = fact.decimal("cost");
            if (duration < 0 || cost.signum() < 0) {
                throw new IllegalStateException("Duración o coste negativos en un hecho de " + fact.key());
            }
            Totals sum = totals.computeIfAbsent(new Key(hourStart(endTime), fact.text("originZoneId"),
                    fact.text("destinationZoneId"), type), k -> new Totals());
            sum.rides++;
            sum.durationMinutes += duration;
            sum.cost = sum.cost.add(cost);
        }

        List<MartPayload.Row> rows = new ArrayList<>();
        for (Map.Entry<Key, Totals> entry : totals.entrySet()) {
            ObjectNode row = JSON.createObjectNode();
            row.put("bucketStart", entry.getKey().bucket().toString());
            row.put("originZoneId", entry.getKey().originZoneId());
            row.put("destinationZoneId", entry.getKey().destinationZoneId());
            row.put("vehicleType", entry.getKey().vehicleType());
            row.put("rides", entry.getValue().rides);
            row.put("totalDurationMinutes", entry.getValue().durationMinutes);
            row.put("totalCost", entry.getValue().cost);
            rows.add(new MartPayload.Row(entry.getKey().bucket(), row));
        }
        return MartPayload.of(windowFrom, windowTo, rows, ignored, MAX_ROWS);
    }

    static Instant hourStart(Instant at) {
        return Instant.ofEpochSecond(Math.floorDiv(at.getEpochSecond(), 3600L) * 3600L);
    }

    private static final class Totals {
        int rides;
        long durationMinutes;
        BigDecimal cost = BigDecimal.ZERO;
    }

    private record Key(Instant bucket, String originZoneId, String destinationZoneId, String vehicleType)
            implements Comparable<Key> {

        @Override
        public int compareTo(Key other) {
            int byBucket = bucket.compareTo(other.bucket);
            if (byBucket != 0) {
                return byBucket;
            }
            int byOrigin = originZoneId.compareTo(other.originZoneId);
            if (byOrigin != 0) {
                return byOrigin;
            }
            int byDestination = destinationZoneId.compareTo(other.destinationZoneId);
            return byDestination != 0 ? byDestination : vehicleType.compareTo(other.vehicleType);
        }
    }
}
