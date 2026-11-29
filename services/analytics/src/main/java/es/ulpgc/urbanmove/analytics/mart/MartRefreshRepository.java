package es.ulpgc.urbanmove.analytics.mart;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class MartRefreshRepository {

    private static final RowMapper<MartRefresh> MAPPER = (rs, row) -> new MartRefresh(
            rs.getString("mart"),
            rs.getTimestamp("refreshed_at").toInstant(),
            rs.getTimestamp("data_up_to").toInstant(),
            rs.getTimestamp("window_from").toInstant(),
            rs.getTimestamp("window_to").toInstant(),
            rs.getInt("rows_written"));

    private final JdbcTemplate jdbc;

    public MartRefreshRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** data_up_to nunca retrocede: si llega una construcción con un valor anterior, se conserva el mayor. */
    public void record(MartRefresh refresh) {
        jdbc.update("""
                INSERT INTO mart_refresh (mart, refreshed_at, data_up_to, window_from, window_to, rows_written)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (mart) DO UPDATE SET
                    refreshed_at = EXCLUDED.refreshed_at,
                    data_up_to = GREATEST(mart_refresh.data_up_to, EXCLUDED.data_up_to),
                    window_from = EXCLUDED.window_from,
                    window_to = EXCLUDED.window_to,
                    rows_written = EXCLUDED.rows_written
                """,
                refresh.mart(), Timestamp.from(refresh.refreshedAt()), Timestamp.from(refresh.dataUpTo()),
                Timestamp.from(refresh.windowFrom()), Timestamp.from(refresh.windowTo()), refresh.rowsWritten());
    }

    public Optional<MartRefresh> find(String mart) {
        return jdbc.query("SELECT * FROM mart_refresh WHERE mart = ?", MAPPER, mart).stream().findFirst();
    }

    public List<MartRefresh> findAll() {
        return jdbc.query("SELECT * FROM mart_refresh ORDER BY mart", MAPPER);
    }
}
