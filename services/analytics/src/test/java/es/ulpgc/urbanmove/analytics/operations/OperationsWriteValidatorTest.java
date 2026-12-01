package es.ulpgc.urbanmove.analytics.operations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class OperationsWriteValidatorTest {

    private static final Instant FROM = Instant.parse("2026-10-12T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-14T00:00:00Z");
    private static final Instant UP_TO = Instant.parse("2026-10-13T15:59:40Z");
    private static final LocalDate DAY = LocalDate.parse("2026-10-13");

    @Test
    void validRowsBecomeRows() {
        List<OperationRow> rows = one(row(DAY, "centro", "SCOOTER", 3, 1, 1, 1, 90));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).zoneId()).isEqualTo("centro");
    }

    @Test
    void anEmptyListIsValidButAMissingOneIsNot() {
        assertThat(OperationsWriteValidator.validate(FROM, TO, UP_TO, List.of())).isEmpty();
        assertThatThrownBy(() -> OperationsWriteValidator.validate(FROM, TO, UP_TO, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("rows");
    }

    @Test
    void theWindowMustBeWholeUtcDays() {
        assertThatThrownBy(() -> OperationsWriteValidator.validate(Instant.parse("2026-10-12T10:00:00Z"), TO, UP_TO,
                List.of())).hasMessageContaining("00:00");
        assertThatThrownBy(() -> OperationsWriteValidator.validate(FROM, Instant.parse("2026-10-14T00:00:01Z"), UP_TO,
                List.of())).hasMessageContaining("00:00");
        assertThatThrownBy(() -> OperationsWriteValidator.validate(TO, FROM, UP_TO, List.of()))
                .hasMessageContaining("anterior");
        assertThatThrownBy(() -> OperationsWriteValidator.validate(FROM, TO, null, List.of()))
                .hasMessageContaining("dataUpTo");
    }

    @Test
    void theDayMustBeInsideTheWindowWhichIsOpenOnTheRight() {
        assertThat(one(row(LocalDate.parse("2026-10-12"), "a", "BIKE", 1, 0, 0, 0, 0))).hasSize(1);
        assertThatThrownBy(() -> one(row(LocalDate.parse("2026-10-14"), "a", "BIKE", 1, 0, 0, 0, 0)))
                .hasMessageContaining("fuera");
        assertThatThrownBy(() -> one(row(LocalDate.parse("2026-10-11"), "a", "BIKE", 1, 0, 0, 0, 0)))
                .hasMessageContaining("fuera");
        assertThatThrownBy(() -> one(row(null, "a", "BIKE", 1, 0, 0, 0, 0))).hasMessageContaining("day");
    }

    @Test
    void zoneAndTypeAreChecked() {
        assertThatThrownBy(() -> one(row(DAY, " ", "BIKE", 1, 0, 0, 0, 0))).hasMessageContaining("zoneId");
        assertThatThrownBy(() -> one(row(DAY, "a", "CAR", 1, 0, 0, 0, 0))).hasMessageContaining("vehicleType");
        assertThat(one(row(DAY, "a", "UNKNOWN", 0, 0, 1, 0, 0))).hasSize(1);
    }

    @Test
    void countsAreMandatoryAndNotNegative() {
        assertThatThrownBy(() -> one(new OperationRowRequest(DAY, "a", "BIKE", 1, null, 0, 0, 0L)))
                .hasMessageContaining("faltan");
        assertThatThrownBy(() -> one(row(DAY, "a", "BIKE", -1, 0, 0, 0, 0))).hasMessageContaining("negativos");
        assertThatThrownBy(() -> one(row(DAY, "a", "BIKE", 1, 0, 0, 0, -5))).hasMessageContaining("negativos");
    }

    @Test
    void theTimedCompletionsNeverExceedTheCompletionsAndNoTimedMeansNoMinutes() {
        assertThatThrownBy(() -> one(row(DAY, "a", "BIKE", 0, 1, 2, 3, 10))).hasMessageContaining("completedTimed");
        assertThat(one(row(DAY, "a", "BIKE", 0, 1, 2, 2, 10))).hasSize(1);
        assertThat(one(row(DAY, "a", "UNKNOWN", 0, 0, 2, 0, 0))).hasSize(1);
        assertThatThrownBy(() -> one(row(DAY, "a", "UNKNOWN", 0, 0, 2, 0, 10))).hasMessageContaining("delayMinutes");
    }

    @Test
    void aRepeatedKeyIsRejected() {
        assertThatThrownBy(() -> OperationsWriteValidator.validate(FROM, TO, UP_TO,
                List.of(row(DAY, "a", "BIKE", 1, 0, 0, 0, 0), row(DAY, "a", "BIKE", 2, 0, 0, 0, 0))))
                .hasMessageContaining("repite");
        assertThat(OperationsWriteValidator.validate(FROM, TO, UP_TO,
                List.of(row(DAY, "a", "BIKE", 1, 0, 0, 0, 0), row(DAY, "b", "BIKE", 2, 0, 0, 0, 0)))).hasSize(2);
    }

    @Test
    void moreThanTheMaximumNumberOfRowsIsRejected() {
        List<OperationRowRequest> rows = java.util.Collections.nCopies(OperationsWriteValidator.MAX_ROWS + 1,
                row(DAY, "a", "BIKE", 1, 0, 0, 0, 0));

        assertThatThrownBy(() -> OperationsWriteValidator.validate(FROM, TO, UP_TO, rows)).hasMessageContaining("5000");
    }

    @Test
    void theAverageDelayIsDerivedFromTheTimedCompletionsAndNullWithoutThem() {
        OperationRow timed = new OperationRow(DAY, "centro", "SCOOTER", 3, 1, 1, 1, 90);
        OperationRow partial = new OperationRow(DAY, "norte", "BIKE", 0, 0, 3, 2, 125);
        OperationRow none = new OperationRow(DAY, "sur", "UNKNOWN", 0, 0, 2, 0, 0);

        assertThat(timed.avgDelayMinutes()).isEqualByComparingTo(new BigDecimal("90.0"));
        // 125 min / 2 completadas = 62,5
        assertThat(partial.avgDelayMinutes()).isEqualByComparingTo(new BigDecimal("62.5"));
        assertThat(none.avgDelayMinutes()).isNull();
    }

    private static List<OperationRow> one(OperationRowRequest row) {
        return OperationsWriteValidator.validate(FROM, TO, UP_TO, List.of(row));
    }

    private static OperationRowRequest row(LocalDate day, String zoneId, String type, int hotspots, int created,
            int completed, int timed, long minutes) {
        return new OperationRowRequest(day, zoneId, type, hotspots, created, completed, timed, minutes);
    }
}
