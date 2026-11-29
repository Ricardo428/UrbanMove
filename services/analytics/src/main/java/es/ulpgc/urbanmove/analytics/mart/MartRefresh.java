package es.ulpgc.urbanmove.analytics.mart;

import java.time.Instant;

/** Cuándo se actualizó un mart por última vez y qué cubrió (tabla mart_refresh). */
public record MartRefresh(String mart, Instant refreshedAt, Instant dataUpTo, Instant windowFrom, Instant windowTo,
        int rowsWritten) {
}
