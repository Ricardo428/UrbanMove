package es.ulpgc.urbanmove.lambdas.marts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
 * Mart de demanda: reservas y viajes sin reserva por franja de 15 minutos, zona y tipo de vehículo. Agrega las
 * peticiones de curated/domain=demand.
 */
final class DemandMart implements Mart {

    static final int BUCKET_MINUTES = 15;
    /** El máximo de filas de un PUT (api-analytics.md, 10). */
    static final int MAX_ROWS = 5000;

    private static final Set<String> TYPES = Set.of("BIKE", "SCOOTER", "UNKNOWN");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public String name() {
        return "demand";
    }

    @Override
    public MartPayload build(LakeReader lake, Instant now, int lookbackDays) {
        LocalDate today = now.atZone(ZoneOffset.UTC).toLocalDate();
        Instant windowFrom = today.minusDays(lookbackDays - 1L).atStartOfDay().toInstant(ZoneOffset.UTC);
        // La franja en curso entra entera: se sustituye en cada ejecución, así que se va completando.
        Instant windowTo = bucketStart(now).plus(Duration.ofMinutes(BUCKET_MINUTES));

        Map<Key, int[]> counts = new TreeMap<>();
        int ignored = 0;
        for (CuratedFacts.Fact fact : CuratedFacts.read(lake, "demand", windowFrom.atZone(ZoneOffset.UTC).toLocalDate(),
                today)) {
            Instant at = fact.instant("at");
            if (at.isBefore(windowFrom) || !at.isBefore(windowTo)) {
                ignored++;
                continue;
            }
            String type = fact.text("vehicleType");
            if (!TYPES.contains(type)) {
                throw new IllegalStateException("Tipo de vehículo desconocido en " + fact.key() + ": " + type);
            }
            int[] cell = counts.computeIfAbsent(new Key(bucketStart(at), fact.text("zoneId"), type), k -> new int[2]);
            switch (fact.text("kind")) {
                case "RESERVATION" -> cell[0]++;
                case "RIDE" -> cell[1]++;
                default -> throw new IllegalStateException("Hecho de demanda con kind desconocido en " + fact.key());
            }
        }

        List<MartPayload.Row> rows = new ArrayList<>();
        for (Map.Entry<Key, int[]> cell : counts.entrySet()) {
            ObjectNode row = JSON.createObjectNode();
            row.put("bucketStart", cell.getKey().bucket().toString());
            row.put("zoneId", cell.getKey().zoneId());
            row.put("vehicleType", cell.getKey().vehicleType());
            row.put("reservations", cell.getValue()[0]);
            row.put("ridesWithoutReservation", cell.getValue()[1]);
            rows.add(new MartPayload.Row(cell.getKey().bucket(), row));
        }
        return MartPayload.of(windowFrom, windowTo, rows, ignored, MAX_ROWS);
    }

    static Instant bucketStart(Instant at) {
        long bucket = Duration.ofMinutes(BUCKET_MINUTES).toSeconds();
        return Instant.ofEpochSecond(Math.floorDiv(at.getEpochSecond(), bucket) * bucket);
    }

    /** Orden por franja, zona y tipo: el mismo curated da siempre las mismas filas en el mismo orden. */
    private record Key(Instant bucket, String zoneId, String vehicleType) implements Comparable<Key> {

        @Override
        public int compareTo(Key other) {
            int byBucket = bucket.compareTo(other.bucket);
            if (byBucket != 0) {
                return byBucket;
            }
            int byZone = zoneId.compareTo(other.zoneId);
            return byZone != 0 ? byZone : vehicleType.compareTo(other.vehicleType);
        }
    }
}
