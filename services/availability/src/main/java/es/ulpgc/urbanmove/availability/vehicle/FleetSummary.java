package es.ulpgc.urbanmove.availability.vehicle;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Recursos por estado, en total y por zona, para la instantánea del dashboard. Los nueve estados vienen siempre,
 * también los que no tienen recursos, para que quien lo lea no tenga que tratar una clave ausente. En cada zona,
 * zoneId va primero y después los nueve estados con su cuenta.
 */
public record FleetSummary(int total, Map<VehicleStatus, Integer> byStatus, List<Map<String, Object>> byZone) {

    /** Un grupo de la consulta: cuántos recursos hay en una zona con un estado. */
    public record ZoneStatusCount(String zoneId, VehicleStatus status, int vehicles) {
    }

    /** Arma el resumen a partir de los grupos (zona, estado) que devuelve la base de datos. */
    public static FleetSummary of(List<ZoneStatusCount> counts) {
        Map<VehicleStatus, Integer> byStatus = zeros();
        Map<String, Map<VehicleStatus, Integer>> perZone = new TreeMap<>();
        int total = 0;
        for (ZoneStatusCount count : counts) {
            byStatus.merge(count.status(), count.vehicles(), Integer::sum);
            perZone.computeIfAbsent(count.zoneId(), zone -> zeros()).merge(count.status(), count.vehicles(),
                    Integer::sum);
            total += count.vehicles();
        }
        List<Map<String, Object>> byZone = new ArrayList<>();
        perZone.forEach((zoneId, zoneCounts) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("zoneId", zoneId);
            zoneCounts.forEach((status, vehicles) -> row.put(status.name(), vehicles));
            byZone.add(row);
        });
        return new FleetSummary(total, byStatus, byZone);
    }

    private static Map<VehicleStatus, Integer> zeros() {
        Map<VehicleStatus, Integer> counts = new EnumMap<>(VehicleStatus.class);
        for (VehicleStatus status : VehicleStatus.values()) {
            counts.put(status, 0);
        }
        return counts;
    }
}
