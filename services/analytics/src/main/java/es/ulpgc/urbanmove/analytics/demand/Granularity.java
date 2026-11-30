package es.ulpgc.urbanmove.analytics.demand;

import java.util.Optional;

/** Cómo se agrupan en el tiempo las filas de la serie. Se agrupa en UTC, sea cual sea la zona horaria de la base. */
public enum Granularity {
    QUARTER_HOUR("15m", "bucket_start"),
    HOUR("hour", "date_trunc('hour', bucket_start AT TIME ZONE 'UTC') AT TIME ZONE 'UTC'"),
    DAY("day", "date_trunc('day', bucket_start AT TIME ZONE 'UTC') AT TIME ZONE 'UTC'");

    private final String wireName;
    private final String bucketSql;

    Granularity(String wireName, String bucketSql) {
        this.wireName = wireName;
        this.bucketSql = bucketSql;
    }

    public String wireName() {
        return wireName;
    }

    public String bucketSql() {
        return bucketSql;
    }

    public static Optional<Granularity> parse(String text) {
        for (Granularity granularity : values()) {
            if (granularity.wireName.equals(text)) {
                return Optional.of(granularity);
            }
        }
        return Optional.empty();
    }
}
