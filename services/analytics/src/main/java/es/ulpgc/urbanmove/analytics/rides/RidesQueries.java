package es.ulpgc.urbanmove.analytics.rides;

import es.ulpgc.urbanmove.analytics.demand.Granularity;
import es.ulpgc.urbanmove.analytics.mart.MartRefresh;
import es.ulpgc.urbanmove.analytics.mart.MartRefreshRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** Las consultas de viajes del dashboard: por franja y los pares origen-destino más frecuentes. */
@Service
public class RidesQueries {

    private final RidesRepository rides;
    private final MartRefreshRepository refreshes;
    private final Clock clock;

    public RidesQueries(RidesRepository rides, MartRefreshRepository refreshes, Clock clock) {
        this.rides = rides;
        this.refreshes = refreshes;
        this.clock = clock;
    }

    SeriesResponse series(Instant from, Instant to, String zoneId, String vehicleType, Granularity granularity) {
        List<SeriesRow> rows = rides.series(from, to, zoneId, vehicleType, granularity).stream()
                .map(SeriesRow::of).toList();
        Optional<MartRefresh> refresh = refresh();
        return new SeriesResponse(refresh.map(MartRefresh::refreshedAt).orElse(null),
                refresh.map(MartRefresh::dataUpTo).orElse(null), granularity.wireName(), rows);
    }

    RoutesResponse routes(Instant from, Instant to, String zoneId, String vehicleType, int limit) {
        List<RouteRow> rows = rides.topRoutes(from, to, zoneId, vehicleType, limit).stream().map(RouteRow::of).toList();
        Optional<MartRefresh> refresh = refresh();
        return new RoutesResponse(refresh.map(MartRefresh::refreshedAt).orElse(null),
                refresh.map(MartRefresh::dataUpTo).orElse(null), "route", rows);
    }

    Instant now() {
        return clock.instant();
    }

    Duration maxSpan() {
        return Duration.ofDays(31);
    }

    private Optional<MartRefresh> refresh() {
        return refreshes.find(RidesMartWriter.REFRESH_NAME);
    }

    public record SeriesResponse(Instant dataAsOf, Instant dataUpTo, String granularity, List<SeriesRow> rows) {
    }

    public record SeriesRow(Instant bucketStart, String originZoneId, String destinationZoneId, String vehicleType,
            int rides, BigDecimal avgDurationMinutes, BigDecimal totalCost) {

        static SeriesRow of(RideRow row) {
            return new SeriesRow(row.bucketStart(), row.originZoneId(), row.destinationZoneId(), row.vehicleType(),
                    row.rides(), row.avgDurationMinutes(), row.totalCost());
        }
    }

    /** Con groupBy=route: en lugar de franjas, los pares origen-destino. */
    public record RoutesResponse(Instant dataAsOf, Instant dataUpTo, String groupBy, List<RouteRow> rows) {
    }

    public record RouteRow(String originZoneId, String destinationZoneId, int rides, BigDecimal avgDurationMinutes,
            BigDecimal totalCost) {

        static RouteRow of(RideRow row) {
            return new RouteRow(row.originZoneId(), row.destinationZoneId(), row.rides(), row.avgDurationMinutes(),
                    row.totalCost());
        }
    }
}
