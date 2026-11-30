package es.ulpgc.urbanmove.lambdas.refinement;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Los días (en UTC, ambos incluidos) cuyas capas se reconstruyen en una ejecución. */
public record DayRange(LocalDate from, LocalDate to) {

    static final int MAX_DAYS = 31;

    public DayRange {
        if (from == null || to == null || from.isAfter(to)) {
            throw new IllegalArgumentException("fromDate no puede ser posterior a toDate");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            throw new IllegalArgumentException("Un rango no puede pasar de " + MAX_DAYS + " días");
        }
    }

    /** Los últimos n días hasta hoy: lo normal cuando EventBridge dispara la Lambda cada minuto. */
    static DayRange lastDays(Clock clock, int n) {
        LocalDate today = clock.instant().atZone(ZoneOffset.UTC).toLocalDate();
        return new DayRange(today.minusDays(n - 1L), today);
    }

    /**
     * El rango de una invocación a mano: {@code {"fromDate":"2026-11-20","toDate":"2026-11-29"}} (toDate es opcional
     * y por defecto es hoy). Sin fromDate, o con el evento de EventBridge, son los últimos {@code lookbackDays}.
     */
    static DayRange of(Map<String, Object> event, Clock clock, int lookbackDays) {
        Object fromText = event == null ? null : event.get("fromDate");
        if (fromText == null) {
            return lastDays(clock, lookbackDays);
        }
        LocalDate today = clock.instant().atZone(ZoneOffset.UTC).toLocalDate();
        Object toText = event.get("toDate");
        return new DayRange(parse("fromDate", fromText), toText == null ? today : parse("toDate", toText));
    }

    List<LocalDate> days() {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            days.add(day);
        }
        return days;
    }

    boolean contains(LocalDate day) {
        return !day.isBefore(from) && !day.isAfter(to);
    }

    private static LocalDate parse(String name, Object text) {
        try {
            return LocalDate.parse(String.valueOf(text));
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(name + " debe ser una fecha AAAA-MM-DD");
        }
    }
}
