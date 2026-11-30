package es.ulpgc.urbanmove.analytics.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class MaintenanceWriteValidatorTest {

    private static final Instant FROM = Instant.parse("2026-10-12T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-14T00:00:00Z");
    private static final Instant UP_TO = Instant.parse("2026-10-13T15:59:40Z");
    private static final LocalDate DAY = LocalDate.parse("2026-10-13");

    @Test
    void validRowsBecomeRows() {
        List<MaintenanceRow> rows = one(row(DAY, "BATTERY_LOW", 6, 5, 4, 4, 768));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).reason()).isEqualTo("BATTERY_LOW");
    }

    @Test
    void anEmptyListIsValidButAMissingOneIsNot() {
        assertThat(MaintenanceWriteValidator.validate(FROM, TO, UP_TO, List.of())).isEmpty();
        assertThatThrownBy(() -> MaintenanceWriteValidator.validate(FROM, TO, UP_TO, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("rows");
    }

    @Test
    void theWindowMustBeWholeUtcDays() {
        assertThatThrownBy(() -> MaintenanceWriteValidator.validate(Instant.parse("2026-10-12T10:00:00Z"), TO, UP_TO,
                List.of())).hasMessageContaining("00:00");
        assertThatThrownBy(() -> MaintenanceWriteValidator.validate(FROM, Instant.parse("2026-10-14T00:00:01Z"), UP_TO,
                List.of())).hasMessageContaining("00:00");
        assertThatThrownBy(() -> MaintenanceWriteValidator.validate(TO, FROM, UP_TO, List.of()))
                .hasMessageContaining("anterior");
        assertThatThrownBy(() -> MaintenanceWriteValidator.validate(FROM, TO, null, List.of()))
                .hasMessageContaining("dataUpTo");
    }

    @Test
    void theDayMustBeInsideTheWindowWhichIsOpenOnTheRight() {
        assertThat(one(row(LocalDate.parse("2026-10-12"), "FAULT", 1, 0, 0, 0, 0))).hasSize(1);
        assertThatThrownBy(() -> one(row(LocalDate.parse("2026-10-14"), "FAULT", 1, 0, 0, 0, 0)))
                .hasMessageContaining("fuera");
        assertThatThrownBy(() -> one(row(LocalDate.parse("2026-10-11"), "FAULT", 1, 0, 0, 0, 0)))
                .hasMessageContaining("fuera");
        assertThatThrownBy(() -> one(row(null, "FAULT", 1, 0, 0, 0, 0))).hasMessageContaining("day");
    }

    @Test
    void theReasonIsOneOfTheKnownOnes() {
        for (String reason : List.of("BATTERY_LOW", "FAULT", "USAGE", "UNKNOWN")) {
            assertThat(one(row(DAY, reason, 1, 0, 0, 0, 0))).hasSize(1);
        }
        assertThatThrownBy(() -> one(row(DAY, "BROKEN", 1, 0, 0, 0, 0))).hasMessageContaining("reason");
        assertThatThrownBy(() -> one(row(DAY, null, 1, 0, 0, 0, 0))).hasMessageContaining("reason");
    }

    @Test
    void countsAreMandatoryAndNotNegative() {
        assertThatThrownBy(() -> one(new MaintenanceRowRequest(DAY, "FAULT", 1, null, 0, 0, 0L)))
                .hasMessageContaining("faltan");
        assertThatThrownBy(() -> one(row(DAY, "FAULT", -1, 0, 0, 0, 0))).hasMessageContaining("negativos");
        assertThatThrownBy(() -> one(row(DAY, "FAULT", 1, 0, 0, 0, -5))).hasMessageContaining("negativos");
    }

    @Test
    void theTimedReturnsNeverExceedTheReturnsAndNoTimedMeansNoMinutes() {
        assertThatThrownBy(() -> one(row(DAY, "FAULT", 1, 1, 2, 3, 10))).hasMessageContaining("returnedTimed");
        assertThat(one(row(DAY, "FAULT", 1, 1, 2, 2, 10))).hasSize(1);
        assertThat(one(row(DAY, "UNKNOWN", 0, 0, 2, 0, 0))).hasSize(1);
        assertThatThrownBy(() -> one(row(DAY, "UNKNOWN", 0, 0, 2, 0, 10))).hasMessageContaining("outOfServiceMinutes");
    }

    @Test
    void aRepeatedKeyIsRejected() {
        assertThatThrownBy(() -> MaintenanceWriteValidator.validate(FROM, TO, UP_TO,
                List.of(row(DAY, "FAULT", 1, 0, 0, 0, 0), row(DAY, "FAULT", 2, 0, 0, 0, 0))))
                .hasMessageContaining("repite");
        assertThat(MaintenanceWriteValidator.validate(FROM, TO, UP_TO,
                List.of(row(DAY, "FAULT", 1, 0, 0, 0, 0), row(DAY, "USAGE", 2, 0, 0, 0, 0)))).hasSize(2);
    }

    @Test
    void moreThanTheMaximumNumberOfRowsIsRejected() {
        List<MaintenanceRowRequest> rows = java.util.Collections.nCopies(MaintenanceWriteValidator.MAX_ROWS + 1,
                row(DAY, "FAULT", 1, 0, 0, 0, 0));

        assertThatThrownBy(() -> MaintenanceWriteValidator.validate(FROM, TO, UP_TO, rows))
                .hasMessageContaining("5000");
    }

    @Test
    void theAverageHoursAreDerivedFromTheTimedReturnsAndNullWithoutThem() {
        MaintenanceRow timed = new MaintenanceRow(DAY, "BATTERY_LOW", 6, 5, 4, 4, 768);
        MaintenanceRow partial = new MaintenanceRow(DAY, "FAULT", 1, 1, 3, 1, 95);
        MaintenanceRow none = new MaintenanceRow(DAY, "UNKNOWN", 0, 0, 2, 0, 0);

        assertThat(timed.avgHoursOutOfService()).isEqualByComparingTo(new BigDecimal("3.2"));
        // 95 min / 1 reincorporación = 1,58 h → 1,6
        assertThat(partial.avgHoursOutOfService()).isEqualByComparingTo(new BigDecimal("1.6"));
        assertThat(none.avgHoursOutOfService()).isNull();
    }

    private static List<MaintenanceRow> one(MaintenanceRowRequest row) {
        return MaintenanceWriteValidator.validate(FROM, TO, UP_TO, List.of(row));
    }

    private static MaintenanceRowRequest row(LocalDate day, String reason, int detected, int withdrawn, int returned,
            int returnedTimed, long minutes) {
        return new MaintenanceRowRequest(day, reason, detected, withdrawn, returned, returnedTimed, minutes);
    }
}
