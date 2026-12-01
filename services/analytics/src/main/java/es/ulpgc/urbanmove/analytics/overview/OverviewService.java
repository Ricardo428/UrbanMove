package es.ulpgc.urbanmove.analytics.overview;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.springframework.stereotype.Service;

/**
 * Pide en paralelo a cada servicio dueño su resumen y los junta. Si uno no responde, su bloque sale null y su fuente
 * DOWN, pero los demás se devuelven igualmente (degradación funcional): el dashboard sigue enseñando lo que sí sabe.
 */
@Service
public class OverviewService {

    static final String AVAILABILITY = "availability";
    static final String MAINTENANCE_ORDERS = "maintenance-orders";
    static final String RELOCATION_ORDERS = "relocation-orders";

    private final OwnerHttp http;
    private final Clock clock;

    public OverviewService(OwnerHttp http, Clock clock) {
        this.http = http;
        this.clock = clock;
    }

    public Overview overview() {
        CompletableFuture<Optional<JsonNode>> fleet = http.getJson(AVAILABILITY, "/api/v1/availability/summary");
        CompletableFuture<Optional<JsonNode>> maintenance =
                http.getJson(MAINTENANCE_ORDERS, "/api/v1/maintenance-orders/summary");
        CompletableFuture<Optional<JsonNode>> relocation =
                http.getJson(RELOCATION_ORDERS, "/api/v1/relocation-orders/summary");
        CompletableFuture.allOf(fleet, maintenance, relocation).join();

        Map<String, String> sources = new LinkedHashMap<>();
        sources.put(AVAILABILITY, status(fleet.join()));
        sources.put(MAINTENANCE_ORDERS, status(maintenance.join()));
        sources.put(RELOCATION_ORDERS, status(relocation.join()));
        return new Overview(clock.instant(), fleet.join().orElse(null), maintenance.join().orElse(null),
                relocation.join().orElse(null), sources);
    }

    private static String status(Optional<JsonNode> block) {
        return block.isPresent() ? "UP" : "DOWN";
    }
}
