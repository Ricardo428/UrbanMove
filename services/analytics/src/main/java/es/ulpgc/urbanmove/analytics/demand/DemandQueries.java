package es.ulpgc.urbanmove.analytics.demand;

import es.ulpgc.urbanmove.analytics.mart.MartRefresh;
import es.ulpgc.urbanmove.analytics.mart.MartRefreshRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** Las dos consultas de demanda: la ventana de la Lambda de recolocación y la serie del dashboard. */
@Service
public class DemandQueries {

    private final DemandRepository demand;
    private final MartRefreshRepository refreshes;
    private final Clock clock;

    public DemandQueries(DemandRepository demand, MartRefreshRepository refreshes, Clock clock) {
        this.demand = demand;
        this.refreshes = refreshes;
        this.clock = clock;
    }

    /** Lanza IllegalArgumentException si windowMinutes no está entre 15 y 180. */
    WindowResponse window(int windowMinutes) {
        DemandWindow window = DemandWindow.of(clock.instant(), windowMinutes);
        List<ZoneDemand> zones = demand.totalsByZoneAndType(window.start(), window.end()).stream()
                .map(ZoneDemand::of).toList();
        Instant dataUpTo = refresh().map(MartRefresh::dataUpTo).orElse(null);
        return new WindowResponse(window.start(), window.end(), dataUpTo, zones);
    }

    SeriesResponse series(Instant from, Instant to, String zoneId, String vehicleType, Granularity granularity) {
        List<SeriesRow> rows = demand.series(from, to, zoneId, vehicleType, granularity).stream()
                .map(SeriesRow::of).toList();
        Optional<MartRefresh> refresh = refresh();
        return new SeriesResponse(refresh.map(MartRefresh::refreshedAt).orElse(null),
                refresh.map(MartRefresh::dataUpTo).orElse(null), granularity.wireName(), rows);
    }

    Instant now() {
        return clock.instant();
    }

    Duration maxSeriesSpan() {
        return Duration.ofDays(31);
    }

    private Optional<MartRefresh> refresh() {
        return refreshes.find(DemandMartWriter.REFRESH_NAME);
    }

    /** Lo que responde GET /demand: la ventana que se ha sumado de verdad (la Lambda la copia tal cual). */
    public record WindowResponse(Instant windowStart, Instant windowEnd, Instant dataUpTo, List<ZoneDemand> zones) {
    }

    public record ZoneDemand(String zoneId, String vehicleType, int reservations, int ridesWithoutReservation,
            int requests) {

        static ZoneDemand of(DemandRow row) {
            return new ZoneDemand(row.zoneId(), row.vehicleType(), row.reservations(),
                    row.ridesWithoutReservation(), row.requests());
        }
    }

    public record SeriesResponse(Instant dataAsOf, Instant dataUpTo, String granularity, List<SeriesRow> rows) {
    }

    public record SeriesRow(Instant bucketStart, String zoneId, String vehicleType, int reservations,
            int ridesWithoutReservation, int requests) {

        static SeriesRow of(DemandRow row) {
            return new SeriesRow(row.bucketStart(), row.zoneId(), row.vehicleType(), row.reservations(),
                    row.ridesWithoutReservation(), row.requests());
        }
    }
}
