package es.ulpgc.urbanmove.analytics.reservations;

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

/** Contrato en docs/apis/api-analytics.md, sección 4 (reservas). Solo ADMIN. */
@RestController
@RequestMapping("/api/v1/analytics/reservations")
public class ReservationsController {

    private final ReservationsQueries queries;

    public ReservationsController(ReservationsQueries queries) {
        this.queries = queries;
    }

    /** Reservas por día de creación, zona y tipo. Un día entra si su comienzo (00:00 UTC) cae en [from, to). */
    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ReservationsQueries.SeriesResponse reservations(@RequestParam(required = false) String from,
            @RequestParam(required = false) String to, @RequestParam(required = false) String zoneId,
            @RequestParam(required = false) String vehicleType,
            @RequestParam(required = false, defaultValue = "day") String granularity) {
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
        if (!granularity.equals("day")) {
            throw ApiException.badRequest("granularity debe ser day");
        }
        return queries.series(start, end, zoneId, vehicleType);
    }

    private static Instant parseInstant(String name, String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest(name + " debe ser una fecha ISO 8601 en UTC, por ejemplo 2026-10-13T15:00:00Z");
        }
    }
}
