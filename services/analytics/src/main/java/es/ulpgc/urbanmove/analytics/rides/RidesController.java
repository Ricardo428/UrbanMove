package es.ulpgc.urbanmove.analytics.rides;

import es.ulpgc.urbanmove.analytics.demand.Granularity;
import es.ulpgc.urbanmove.analytics.demand.VehicleTypes;
import es.ulpgc.urbanmove.common.error.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Contrato en docs/apis/api-analytics.md, sección 3 (viajes). Solo ADMIN. */
@RestController
@RequestMapping("/api/v1/analytics/rides")
public class RidesController {

    static final int DEFAULT_LIMIT = 10;
    static final int MAX_LIMIT = 50;

    private final RidesQueries queries;

    public RidesController(RidesQueries queries) {
        this.queries = queries;
    }

    /**
     * Por franja (hora o día) o, con groupBy=route, los pares origen-destino con más viajes. zoneId filtra por zona
     * de origen.
     */
    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Object rides(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
            @RequestParam(required = false) String zoneId, @RequestParam(required = false) String vehicleType,
            @RequestParam(required = false, defaultValue = "hour") String granularity,
            @RequestParam(required = false) String groupBy, @RequestParam(required = false) String limit) {
        Instant end = to == null ? queries.now() : parseInstant("to", to);
        Instant start = from == null ? end.minus(Duration.ofHours(24)) : parseInstant("from", from);
        if (!start.isBefore(end)) {
            throw ApiException.badRequest("from debe ser anterior a to");
        }
        if (Duration.between(start, end).compareTo(queries.maxSpan()) > 0) {
            throw ApiException.badRequest("El intervalo no puede superar 31 días");
        }
        if (vehicleType != null && !VehicleTypes.QUERYABLE.contains(vehicleType)) {
            throw ApiException.badRequest("vehicleType debe ser BIKE o SCOOTER");
        }
        if (groupBy != null && !groupBy.equals("route")) {
            throw ApiException.badRequest("groupBy solo admite route");
        }
        if (groupBy == null) {
            if (limit != null) {
                throw ApiException.badRequest("limit solo se usa con groupBy=route");
            }
            Granularity bucket = Granularity.parse(granularity).filter(g -> g != Granularity.QUARTER_HOUR)
                    .orElseThrow(() -> ApiException.badRequest("granularity debe ser hour o day"));
            return queries.series(start, end, zoneId, vehicleType, bucket);
        }
        return queries.routes(start, end, zoneId, vehicleType, parseLimit(limit));
    }

    private static int parseLimit(String text) {
        if (text == null) {
            return DEFAULT_LIMIT;
        }
        try {
            int limit = Integer.parseInt(text.trim());
            if (limit >= 1 && limit <= MAX_LIMIT) {
                return limit;
            }
        } catch (NumberFormatException e) {
            // cae al error de abajo
        }
        throw ApiException.badRequest("limit debe estar entre 1 y " + MAX_LIMIT);
    }

    private static Instant parseInstant(String name, String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest(name + " debe ser una fecha ISO 8601 en UTC, por ejemplo 2026-10-13T15:00:00Z");
        }
    }
}
