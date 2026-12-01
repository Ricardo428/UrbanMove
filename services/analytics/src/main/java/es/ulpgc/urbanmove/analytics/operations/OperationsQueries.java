package es.ulpgc.urbanmove.analytics.operations;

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

/** La consulta de operaciones del dashboard: por día, zona y tipo, con el retraso medio de las órdenes completadas. */
@Service
public class OperationsQueries {

    private final OperationsRepository operations;
    private final MartRefreshRepository refreshes;
    private final Clock clock;

    public OperationsQueries(OperationsRepository operations, MartRefreshRepository refreshes, Clock clock) {
        this.operations = operations;
        this.refreshes = refreshes;
        this.clock = clock;
    }

    SeriesResponse series(Instant from, Instant to, String zoneId, String vehicleType) {
        List<SeriesRow> rows = operations.series(from, to, zoneId, vehicleType).stream().map(SeriesRow::of).toList();
        Optional<MartRefresh> refresh = refreshes.find(OperationsMartWriter.REFRESH_NAME);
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

    public record SeriesRow(LocalDate day, String zoneId, String vehicleType, int hotspots, int ordersCreated,
            int ordersCompleted, BigDecimal avgDelayMinutes) {

        static SeriesRow of(OperationRow row) {
            return new SeriesRow(row.day(), row.zoneId(), row.vehicleType(), row.hotspots(), row.ordersCreated(),
                    row.ordersCompleted(), row.avgDelayMinutes());
        }
    }
}
