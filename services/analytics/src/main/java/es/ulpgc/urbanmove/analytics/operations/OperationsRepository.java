package es.ulpgc.urbanmove.analytics.operations;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OperationsRepository {

    private static final int BATCH_SIZE = 500;
    /** El día (DATE) como instante UTC, para comparar con los límites de la consulta. */
    private static final String DAY_START = "(day::timestamp AT TIME ZONE 'UTC')";

    private final JdbcTemplate jdbc;

    public OperationsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Sustituye todo lo de los días [from, to) por las filas dadas. El llamador debe abrir la transacción. */
    void replaceWindow(LocalDate from, LocalDate to, List<OperationRow> rows) {
        jdbc.update("DELETE FROM mart_operations WHERE day >= ? AND day < ?", from, to);
        jdbc.batchUpdate("""
                INSERT INTO mart_operations (day, zone_id, vehicle_type, hotspots, orders_created, orders_completed,
                                             completed_timed, completed_delay_minutes)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, rows, BATCH_SIZE, (ps, row) -> {
                    ps.setObject(1, row.day());
                    ps.setString(2, row.zoneId());
                    ps.setString(3, row.vehicleType());
                    ps.setInt(4, row.hotspots());
                    ps.setInt(5, row.ordersCreated());
                    ps.setInt(6, row.ordersCompleted());
                    ps.setInt(7, row.completedTimed());
                    ps.setLong(8, row.delayMinutes());
                });
    }

    /** Un día entra si su comienzo (00:00 UTC) está en [from, to), como las franjas de los demás marts. */
    List<OperationRow> series(Instant from, Instant to, String zoneId, String vehicleType) {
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
        return jdbc.query("SELECT day, zone_id, vehicle_type, SUM(hotspots) AS hotspots,"
                + " SUM(orders_created) AS orders_created, SUM(orders_completed) AS orders_completed,"
                + " SUM(completed_timed) AS completed_timed, SUM(completed_delay_minutes) AS delay_minutes"
                + " FROM mart_operations WHERE " + DAY_START + " >= ? AND " + DAY_START + " < ?" + filters
                + " GROUP BY day, zone_id, vehicle_type ORDER BY day, zone_id, vehicle_type",
                (rs, row) -> new OperationRow(rs.getObject("day", LocalDate.class), rs.getString("zone_id"),
                        rs.getString("vehicle_type"), rs.getInt("hotspots"), rs.getInt("orders_created"),
                        rs.getInt("orders_completed"), rs.getInt("completed_timed"), rs.getLong("delay_minutes")),
                args.toArray());
    }
}
