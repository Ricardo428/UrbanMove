package es.ulpgc.urbanmove.analytics.reservations;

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

/** La consulta de reservas del dashboard: por día, zona y tipo, con las pendientes y la tasa de caducidad. */
@Service
public class ReservationsQueries {

    private final ReservationsRepository reservations;
    private final MartRefreshRepository refreshes;
    private final Clock clock;

    public ReservationsQueries(ReservationsRepository reservations, MartRefreshRepository refreshes, Clock clock) {
        this.reservations = reservations;
        this.refreshes = refreshes;
        this.clock = clock;
    }

    SeriesResponse series(Instant from, Instant to, String zoneId, String vehicleType) {
        List<SeriesRow> rows = reservations.series(from, to, zoneId, vehicleType).stream().map(SeriesRow::of).toList();
        Optional<MartRefresh> refresh = refreshes.find(ReservationsMartWriter.REFRESH_NAME);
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

    public record SeriesRow(LocalDate day, String zoneId, String vehicleType, int created, int used, int cancelled,
            int expired, int pending, BigDecimal expiredRate) {

        static SeriesRow of(ReservationRow row) {
            return new SeriesRow(row.day(), row.zoneId(), row.vehicleType(), row.created(), row.used(),
                    row.cancelled(), row.expired(), row.pending(), row.expiredRate());
        }
    }
}
