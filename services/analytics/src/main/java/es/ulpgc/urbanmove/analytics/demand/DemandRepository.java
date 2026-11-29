package es.ulpgc.urbanmove.analytics.demand;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DemandRepository {

    private static final int BATCH_SIZE = 500;

    private final JdbcTemplate jdbc;

    public DemandRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Sustituye todo lo de [from, to) por las filas dadas. El llamador debe abrir la transacción. */
    void replaceWindow(Instant from, Instant to, List<DemandRow> rows) {
        jdbc.update("DELETE FROM mart_demand WHERE bucket_start >= ? AND bucket_start < ?",
                Timestamp.from(from), Timestamp.from(to));
        jdbc.batchUpdate("""
                INSERT INTO mart_demand (bucket_start, zone_id, vehicle_type, reservations, rides_without_reservation)
                VALUES (?, ?, ?, ?, ?)
                """, rows, BATCH_SIZE, (ps, row) -> {
                    ps.setTimestamp(1, Timestamp.from(row.bucketStart()));
                    ps.setString(2, row.zoneId());
                    ps.setString(3, row.vehicleType());
                    ps.setInt(4, row.reservations());
                    ps.setInt(5, row.ridesWithoutReservation());
                });
    }

    /**
     * Total por zona y tipo en [start, end), de más a menos peticiones. Solo las combinaciones con alguna petición, y
     * sin las de tipo desconocido: la regla de recolocación necesita el tipo.
     */
    List<DemandRow> totalsByZoneAndType(Instant start, Instant end) {
        return jdbc.query("""
                SELECT zone_id, vehicle_type,
                       SUM(reservations) AS reservations,
                       SUM(rides_without_reservation) AS rides_without_reservation
                FROM mart_demand
                WHERE bucket_start >= ? AND bucket_start < ? AND vehicle_type <> 'UNKNOWN'
                GROUP BY zone_id, vehicle_type
                HAVING SUM(reservations + rides_without_reservation) > 0
                ORDER BY SUM(reservations + rides_without_reservation) DESC, zone_id, vehicle_type
                """, (rs, row) -> new DemandRow(null, rs.getString("zone_id"), rs.getString("vehicle_type"),
                rs.getInt("reservations"), rs.getInt("rides_without_reservation")),
                Timestamp.from(start), Timestamp.from(end));
    }

    /** La serie por franja para el dashboard. zoneId y vehicleType son filtros opcionales (null: todos). */
    List<DemandRow> series(Instant from, Instant to, String zoneId, String vehicleType, Granularity granularity) {
        List<Object> args = new ArrayList<>();
        args.add(Timestamp.from(from));
        args.add(Timestamp.from(to));
        StringBuilder filters = new StringBuilder();
        if (zoneId != null) {
            filters.append(" AND zone_id = ?");
            args.add(zoneId);
        }
        if (vehicleType != null) {
            filters.append(" AND vehicle_type = ?");
            args.add(vehicleType);
        }
        // La expresión sale de un enum, nunca del cliente.
        String bucket = granularity.bucketSql();
        return jdbc.query("SELECT " + bucket + " AS bucket, zone_id, vehicle_type,"
                + " SUM(reservations) AS reservations, SUM(rides_without_reservation) AS rides_without_reservation"
                + " FROM mart_demand WHERE bucket_start >= ? AND bucket_start < ?" + filters
                + " GROUP BY bucket, zone_id, vehicle_type ORDER BY bucket, zone_id, vehicle_type",
                (rs, row) -> new DemandRow(rs.getTimestamp("bucket").toInstant(), rs.getString("zone_id"),
                        rs.getString("vehicle_type"), rs.getInt("reservations"),
                        rs.getInt("rides_without_reservation")),
                args.toArray());
    }
}
