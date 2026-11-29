package es.ulpgc.urbanmove.analytics.mart;

import java.time.Instant;

public record MartWriteResult(String mart, Instant windowFrom, Instant windowTo, int rowsWritten,
        Instant refreshedAt) {
}
