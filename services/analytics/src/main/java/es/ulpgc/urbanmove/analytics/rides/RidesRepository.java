package es.ulpgc.urbanmove.analytics.rides;

import es.ulpgc.urbanmove.analytics.demand.Granularity;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RidesRepository {

    private static final int BATCH_SIZE = 500;

    private final JdbcTemplate jdbc;

    public RidesRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Sustituye todo lo de [from, to) por las filas dadas. El llamador debe abrir la transacción. */
    void replaceWindow(Instant from, Instant to, List<RideRow> rows) {
        jdbc.update("DELETE FROM mart_rides WHERE bucket_start >= ? AND bucket_start < ?",
                Timestamp.from(from), Timestamp.from(to));
        jdbc.batchUpdate("""
                INSERT INTO mart_rides (bucket_start, origin_zone_id, destination_zone_id, vehicle_type, rides,
                                        total_duration_minutes, total_cost)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, rows, BATCH_SIZE, (ps, row) -> {
                    ps.setTimestamp(1, Timestamp.from(row.bucketStart()));
                    ps.setString(2, row.originZoneId());
                    ps.setString(3, row.destinationZoneId());
                    ps.setString(4, row.vehicleType());
                    ps.setInt(5, row.rides());
                    ps.setLong(6, row.totalDurationMinutes());
                    ps.setBigDecimal(7, row.totalCost());
                });
    }

    /**
     * Los viajes por franja, origen, destino y tipo. zoneId filtra por zona de origen, la del lugar donde se cogió el
     * recurso. zoneId y vehicleType son opcionales (null: todos).
     */
    List<RideRow> series(Instant from, Instant to, String zoneId, String vehicleType, Granularity granularity) {
        Filter filter = Filter.of(from, to, zoneId, vehicleType);
        // La expresión sale de un enum, nunca del cliente.
        String bucket = granularity.bucketSql();
        return jdbc.query("SELECT " + bucket + " AS bucket, origin_zone_id, destination_zone_id, vehicle_type,"
                + " SUM(rides) AS rides, SUM(total_duration_minutes) AS duration, SUM(total_cost) AS cost"
                + " FROM mart_rides WHERE bucket_start >= ? AND bucket_start < ?" + filter.sql()
                + " GROUP BY bucket, origin_zone_id, destination_zone_id, vehicle_type"
                + " ORDER BY bucket, origin_zone_id, destination_zone_id, vehicle_type",
                (rs, row) -> new RideRow(rs.getTimestamp("bucket").toInstant(), rs.getString("origin_zone_id"),
                        rs.getString("destination_zone_id"), rs.getString("vehicle_type"), rs.getInt("rides"),
                        rs.getLong("duration"), rs.getBigDecimal("cost")),
                filter.args());
    }

    /** Los pares origen-destino con más viajes (sumando los tipos y las horas), de más a menos. */
    List<RideRow> topRoutes(Instant from, Instant to, String zoneId, String vehicleType, int limit) {
        Filter filter = Filter.of(from, to, zoneId, vehicleType);
        List<Object> args = new ArrayList<>(List.of(filter.args()));
        args.add(limit);
        return jdbc.query("SELECT origin_zone_id, destination_zone_id,"
                + " SUM(rides) AS rides, SUM(total_duration_minutes) AS duration, SUM(total_cost) AS cost"
                + " FROM mart_rides WHERE bucket_start >= ? AND bucket_start < ?" + filter.sql()
                + " GROUP BY origin_zone_id, destination_zone_id HAVING SUM(rides) > 0"
                + " ORDER BY SUM(rides) DESC, origin_zone_id, destination_zone_id LIMIT ?",
                (rs, row) -> new RideRow(null, rs.getString("origin_zone_id"), rs.getString("destination_zone_id"),
                        null, rs.getInt("rides"), rs.getLong("duration"), rs.getBigDecimal("cost")),
                args.toArray());
    }

    private record Filter(String sql, Object[] args) {

        static Filter of(Instant from, Instant to, String zoneId, String vehicleType) {
            List<Object> args = new ArrayList<>();
            args.add(Timestamp.from(from));
            args.add(Timestamp.from(to));
            StringBuilder sql = new StringBuilder();
            if (zoneId != null) {
                sql.append(" AND origin_zone_id = ?");
                args.add(zoneId);
            }
            if (vehicleType != null) {
                sql.append(" AND vehicle_type = ?");
                args.add(vehicleType);
            }
            return new Filter(sql.toString(), args.toArray());
        }
    }
}
