package es.ulpgc.urbanmove.analytics.reservations;

import java.time.LocalDate;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ReservationsRepository {

    private static final int BATCH_SIZE = 500;
    /** El día (DATE) como instante UTC, para comparar con los límites de la consulta. */
    private static final String DAY_START = "(day::timestamp AT TIME ZONE 'UTC')";

    private final JdbcTemplate jdbc;

    public ReservationsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Sustituye todo lo de los días [from, to) por las filas dadas. El llamador debe abrir la transacción. */
    void replaceWindow(LocalDate from, LocalDate to, List<ReservationRow> rows) {
        jdbc.update("DELETE FROM mart_reservations WHERE day >= ? AND day < ?", from, to);
        jdbc.batchUpdate("""
                INSERT INTO mart_reservations (day, zone_id, vehicle_type, created, used, cancelled, expired)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, rows, BATCH_SIZE, (ps, row) -> {
                    ps.setObject(1, row.day());
                    ps.setString(2, row.zoneId());
                    ps.setString(3, row.vehicleType());
                    ps.setInt(4, row.created());
                    ps.setInt(5, row.used());
                    ps.setInt(6, row.cancelled());
                    ps.setInt(7, row.expired());
                });
    }

    /** Un día entra si su comienzo (00:00 UTC) está en [from, to), como las franjas de los demás marts. */
    List<ReservationRow> series(Instant from, Instant to, String zoneId, String vehicleType) {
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
        return jdbc.query("SELECT day, zone_id, vehicle_type, SUM(created) AS created, SUM(used) AS used,"
                + " SUM(cancelled) AS cancelled, SUM(expired) AS expired FROM mart_reservations"
                + " WHERE " + DAY_START + " >= ? AND " + DAY_START + " < ?" + filters
                + " GROUP BY day, zone_id, vehicle_type ORDER BY day, zone_id, vehicle_type",
                (rs, row) -> new ReservationRow(rs.getObject("day", LocalDate.class), rs.getString("zone_id"),
                        rs.getString("vehicle_type"), rs.getInt("created"), rs.getInt("used"), rs.getInt("cancelled"),
                        rs.getInt("expired")),
                args.toArray());
    }
}
