package es.ulpgc.urbanmove.analytics.overview;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Map;

/**
 * La instantánea "ahora mismo" del dashboard (docs/apis/api-analytics.md, sección 7). Cada bloque es lo que contestó su
 * dueño, tal cual, o null si no respondió; sources dice cuáles respondieron.
 */
public record Overview(Instant generatedAt, JsonNode fleet, JsonNode maintenanceOrders, JsonNode relocationOrders,
        Map<String, String> sources) {
}
