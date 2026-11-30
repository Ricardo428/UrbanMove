package es.ulpgc.urbanmove.analytics.maintenance;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class MaintenanceRepository {

    private static final int BATCH_SIZE = 500;
    /** El día (DATE) como instante UTC, para comparar con los límites de la consulta. */
    private static final String DAY_START = "(day::timestamp AT TIME ZONE 'UTC')";

    private final JdbcTemplate jdbc;

    public MaintenanceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Sustituye todo lo de los días [from, to) por las filas dadas. El llamador debe abrir la transacción. */
    void replaceWindow(LocalDate from, LocalDate to, List<MaintenanceRow> rows) {
        jdbc.update("DELETE FROM mart_maintenance WHERE day >= ? AND day < ?", from, to);
        jdbc.batchUpdate("""
                INSERT INTO mart_maintenance (day, reason, detected, withdrawn, returned, returned_timed,
                                              out_of_service_minutes)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, rows, BATCH_SIZE, (ps, row) -> {
                    ps.setObject(1, row.day());
                    ps.setString(2, row.reason());
                    ps.setInt(3, row.detected());
                    ps.setInt(4, row.withdrawn());
                    ps.setInt(5, row.returned());
                    ps.setInt(6, row.returnedTimed());
                    ps.setLong(7, row.outOfServiceMinutes());
                });
    }

    /** Un día entra si su comienzo (00:00 UTC) está en [from, to). reason es opcional (null: todos). */
    List<MaintenanceRow> series(Instant from, Instant to, String reason) {
        List<Object> args = new ArrayList<>();
        args.add(Timestamp.from(from));
        args.add(Timestamp.from(to));
        String filter = "";
        if (reason != null) {
            filter = " AND reason = ?";
            args.add(reason);
        }
        return jdbc.query("SELECT day, reason, SUM(detected) AS detected, SUM(withdrawn) AS withdrawn,"
                + " SUM(returned) AS returned, SUM(returned_timed) AS returned_timed,"
                + " SUM(out_of_service_minutes) AS minutes FROM mart_maintenance"
                + " WHERE " + DAY_START + " >= ? AND " + DAY_START + " < ?" + filter
                + " GROUP BY day, reason ORDER BY day, reason",
                (rs, row) -> new MaintenanceRow(rs.getObject("day", LocalDate.class), rs.getString("reason"),
                        rs.getInt("detected"), rs.getInt("withdrawn"), rs.getInt("returned"),
                        rs.getInt("returned_timed"), rs.getLong("minutes")),
                args.toArray());
    }
}
