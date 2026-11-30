package es.ulpgc.urbanmove.lambdas.marts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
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
        for (LocalDate day = windowFrom.atZone(ZoneOffset.UTC).toLocalDate(); !day.isAfter(today); day = day.plusDays(1)) {
            for (String key : lake.list(LakeKeys.curatedDay("demand", day))) {
                for (String line : lake.read(key).split("\n")) {
                    if (line.isBlank()) {
                        continue;
                    }
                    JsonNode fact = parse(line, key);
                    Instant at = Instant.parse(text(fact, "at", key));
                    if (at.isBefore(windowFrom) || !at.isBefore(windowTo)) {
                        ignored++;
                        continue;
                    }
                    String type = text(fact, "vehicleType", key);
                    if (!TYPES.contains(type)) {
                        throw new IllegalStateException("Tipo de vehículo desconocido en " + key + ": " + type);
                    }
                    int[] cell = counts.computeIfAbsent(new Key(bucketStart(at), text(fact, "zoneId", key), type),
                            k -> new int[2]);
                    switch (text(fact, "kind", key)) {
                        case "RESERVATION" -> cell[0]++;
                        case "RIDE" -> cell[1]++;
                        default -> throw new IllegalStateException("Hecho de demanda con kind desconocido en " + key);
                    }
                }
            }
        }

        List<Map.Entry<Key, int[]>> cells = new ArrayList<>(counts.entrySet());
        // Un PUT admite 5000 filas. Si hubiera más, se dejan fuera las franjas más antiguas, que ya se escribieron en
        // ejecuciones anteriores y no cambian; la ventana se acorta para no borrarlas.
        int first = 0;
        while (cells.size() - first > MAX_ROWS) {
            Instant oldest = cells.get(first).getKey().bucket();
            while (first < cells.size() && cells.get(first).getKey().bucket().equals(oldest)) {
                first++;
            }
        }
        if (first > 0 && first < cells.size()) {
            windowFrom = cells.get(first).getKey().bucket();
        }
        List<ObjectNode> rows = new ArrayList<>();
        for (Map.Entry<Key, int[]> cell : cells.subList(first, cells.size())) {
            ObjectNode row = JSON.createObjectNode();
            row.put("bucketStart", cell.getKey().bucket().toString());
            row.put("zoneId", cell.getKey().zoneId());
            row.put("vehicleType", cell.getKey().vehicleType());
            row.put("reservations", cell.getValue()[0]);
            row.put("ridesWithoutReservation", cell.getValue()[1]);
            rows.add(row);
        }
        return new MartPayload(windowFrom, windowTo, rows, ignored);
    }

    static Instant bucketStart(Instant at) {
        long bucket = Duration.ofMinutes(BUCKET_MINUTES).toSeconds();
        return Instant.ofEpochSecond(Math.floorDiv(at.getEpochSecond(), bucket) * bucket);
    }

    private static JsonNode parse(String line, String key) {
        try {
            return JSON.readTree(line);
        } catch (IOException e) {
            throw new IllegalStateException("Línea que no es JSON en " + key, e);
        }
    }

    private static String text(JsonNode fact, String field, String key) {
        JsonNode value = fact.get(field);
        if (value == null || value.isNull() || value.asText().isBlank()) {
            throw new IllegalStateException("Falta " + field + " en un hecho de " + key);
        }
        return value.asText();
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
