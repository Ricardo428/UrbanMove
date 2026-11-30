package es.ulpgc.urbanmove.analytics.maintenance;

import es.ulpgc.urbanmove.analytics.mart.MartRefresh;
import es.ulpgc.urbanmove.analytics.mart.MartRefreshRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** La consulta de mantenimiento del dashboard: por día y motivo, con las horas medias fuera de servicio. */
@Service
public class MaintenanceQueries {

    private final MaintenanceRepository maintenance;
    private final MartRefreshRepository refreshes;
    private final Clock clock;

    public MaintenanceQueries(MaintenanceRepository maintenance, MartRefreshRepository refreshes, Clock clock) {
        this.maintenance = maintenance;
        this.refreshes = refreshes;
        this.clock = clock;
    }

    SeriesResponse series(Instant from, Instant to, String reason) {
        List<SeriesRow> rows = maintenance.series(from, to, reason).stream().map(SeriesRow::of).toList();
        Optional<MartRefresh> refresh = refreshes.find(MaintenanceMartWriter.REFRESH_NAME);
        return new SeriesResponse(refresh.map(MartRefresh::refreshedAt).orElse(null),
                refresh.map(MartRefresh::dataUpTo).orElse(null), "day", rows);
    }

    Instant now() {
        return clock.instant();
    }

    Duration maxSpan() {
        return Duration.ofDays(31);
    }

    public record SeriesResponse(Instant dataAsOf, Instant dataUpTo, String granularity, List<SeriesRow> rows) {
    }

    public record SeriesRow(LocalDate day, String reason, int detected, int withdrawn, int returned,
            BigDecimal avgHoursOutOfService) {

        static SeriesRow of(MaintenanceRow row) {
            return new SeriesRow(row.day(), row.reason(), row.detected(), row.withdrawn(), row.returned(),
                    row.avgHoursOutOfService());
        }
    }
}
