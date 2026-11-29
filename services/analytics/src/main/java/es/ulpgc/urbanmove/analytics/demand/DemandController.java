package es.ulpgc.urbanmove.analytics.demand;

import es.ulpgc.urbanmove.common.error.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Contrato en docs/apis/api-analytics.md, secciones 1 (demanda) y 2 (serie de demanda). Solo ADMIN. */
@RestController
@RequestMapping("/api/v1/analytics/demand")
public class DemandController {

    private static final int DEFAULT_WINDOW_MINUTES = 60;

    private final DemandQueries queries;

    public DemandController(DemandQueries queries) {
        this.queries = queries;
    }

    /** Peticiones por zona y tipo en los últimos windowMinutes (por defecto 60): lo que usa la Lambda de recolocación. */
    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public DemandQueries.WindowResponse window(@RequestParam(required = false) String windowMinutes) {
        int minutes = DEFAULT_WINDOW_MINUTES;
        if (windowMinutes != null) {
            try {
                minutes = Integer.parseInt(windowMinutes.trim());
            } catch (NumberFormatException e) {
                throw ApiException.badRequest(windowMinutesMessage());
            }
        }
        try {
            return queries.window(minutes);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
    }

    @GetMapping("/series")
    @PreAuthorize("hasRole('ADMIN')")
    public DemandQueries.SeriesResponse series(@RequestParam(required = false) String from,
            @RequestParam(required = false) String to, @RequestParam(required = false) String zoneId,
            @RequestParam(required = false) String vehicleType,
            @RequestParam(required = false, defaultValue = "hour") String granularity) {
        Instant end = to == null ? queries.now() : parseInstant("to", to);
        Instant start = from == null ? end.minus(Duration.ofHours(24)) : parseInstant("from", from);
        if (!start.isBefore(end)) {
            throw ApiException.badRequest("from debe ser anterior a to");
        }
        if (Duration.between(start, end).compareTo(queries.maxSeriesSpan()) > 0) {
            throw ApiException.badRequest("El intervalo no puede superar 31 días");
        }
        if (vehicleType != null && !VehicleTypes.QUERYABLE.contains(vehicleType)) {
            throw ApiException.badRequest("vehicleType debe ser BIKE o SCOOTER");
        }
        Granularity bucket = Granularity.parse(granularity)
                .orElseThrow(() -> ApiException.badRequest("granularity debe ser 15m, hour o day"));
        return queries.series(start, end, zoneId, vehicleType, bucket);
    }

    private static Instant parseInstant(String name, String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest(name + " debe ser una fecha ISO 8601 en UTC, por ejemplo 2026-10-13T15:00:00Z");
        }
    }

    private static String windowMinutesMessage() {
        return "windowMinutes debe estar entre " + DemandWindow.MIN_MINUTES + " y " + DemandWindow.MAX_MINUTES;
    }
}
