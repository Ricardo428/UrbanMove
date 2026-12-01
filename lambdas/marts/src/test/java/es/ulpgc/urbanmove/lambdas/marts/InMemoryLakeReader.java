package es.ulpgc.urbanmove.lambdas.marts;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Un Data Lake en memoria para probar sin S3. */
final class InMemoryLakeReader implements LakeReader {

    final Map<String, String> objects = new TreeMap<>();

    @Override
    public List<String> list(String prefix) {
        return objects.keySet().stream().filter(key -> key.startsWith(prefix)).toList();
    }

    @Override
    public String read(String key) {
        String content = objects.get(key);
        if (content == null) {
            throw new IllegalStateException("No existe " + key);
        }
        return content;
    }

    /** Añade un hecho de demanda al fichero de su día, como lo deja la Lambda de refinado. */
    void addDemand(String day, String requestId, String kind, String zoneId, String vehicleType, String at) {
        String key = "curated/domain=demand/event_date=" + day + "/requests.jsonl";
        String line = "{\"requestId\":\"" + requestId + "\",\"kind\":\"" + kind + "\",\"zoneId\":\"" + zoneId
                + "\",\"vehicleType\":\"" + vehicleType + "\",\"at\":\"" + at + "\"}\n";
        objects.merge(key, line, String::concat);
    }

    /** Añade un viaje terminado al fichero de su día, como lo deja la Lambda de refinado. */
    void addRide(String day, String rideId, String origin, String destination, String vehicleType, String endTime,
            int durationMinutes, String cost) {
        String key = "curated/domain=rides/event_date=" + day + "/finished.jsonl";
        String line = "{\"rideId\":\"" + rideId + "\",\"originZoneId\":\"" + origin
                + "\",\"destinationZoneId\":\"" + destination + "\",\"vehicleType\":\"" + vehicleType
                + "\",\"endTime\":\"" + endTime + "\",\"durationMinutes\":" + durationMinutes + ",\"cost\":\""
                + cost + "\"}\n";
        objects.merge(key, line, String::concat);
    }

    /** Añade una reserva con su desenlace al fichero de su día de creación, como lo deja la Lambda de refinado. */
    void addReservation(String day, String reservationId, String zoneId, String vehicleType, String createdAt,
            String outcome) {
        String key = "curated/domain=reservations/event_date=" + day + "/reservations.jsonl";
        String line = "{\"reservationId\":\"" + reservationId + "\",\"zoneId\":\"" + zoneId
                + "\",\"vehicleType\":\"" + vehicleType + "\",\"createdAt\":\"" + createdAt
                + "\",\"outcome\":\"" + outcome + "\"}\n";
        objects.merge(key, line, String::concat);
    }

    /** Añade un hecho de mantenimiento al fichero de su día, como lo deja la Lambda de refinado. */
    void addMaintenance(String day, String kind, String reason, String at, Integer outOfServiceMinutes) {
        String key = "curated/domain=maintenance/event_date=" + day + "/events.jsonl";
        String line = "{\"kind\":\"" + kind + "\",\"reason\":\"" + reason + "\",\"at\":\"" + at + "\""
                + (outOfServiceMinutes == null ? "" : ",\"outOfServiceMinutes\":" + outOfServiceMinutes) + "}\n";
        objects.merge(key, line, String::concat);
    }

    /** Añade un hecho de operaciones (recolocación) al fichero de su día, como lo deja la Lambda de refinado. */
    void addOperation(String day, String kind, String zoneId, String vehicleType, String at, Integer delayMinutes) {
        String key = "curated/domain=operations/event_date=" + day + "/events.jsonl";
        String line = "{\"kind\":\"" + kind + "\",\"zoneId\":\"" + zoneId + "\",\"vehicleType\":\"" + vehicleType
                + "\",\"at\":\"" + at + "\"" + (delayMinutes == null ? "" : ",\"delayMinutes\":" + delayMinutes)
                + "}\n";
        objects.merge(key, line, String::concat);
    }

    void setWatermark(String refinedUpTo) {
        objects.put("curated/_meta/refinement.json", "{\"refinedUpTo\":\"" + refinedUpTo + "\"}\n");
    }
}
