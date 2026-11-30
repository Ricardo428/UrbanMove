package es.ulpgc.urbanmove.analytics.reservations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReservationsWriteValidatorTest {

    private static final Instant FROM = Instant.parse("2026-10-12T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-14T00:00:00Z");
    private static final Instant UP_TO = Instant.parse("2026-10-13T15:59:40Z");
    private static final LocalDate DAY = LocalDate.parse("2026-10-13");

    @Test
    void validRowsBecomeRows() {
        List<ReservationRow> rows = one(row(DAY, "a", "BIKE", 20, 12, 3, 4));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).pending()).isEqualTo(1);
    }

    @Test
    void anEmptyListIsValidButAMissingOneIsNot() {
        assertThat(ReservationsWriteValidator.validate(FROM, TO, UP_TO, List.of())).isEmpty();
        assertThatThrownBy(() -> ReservationsWriteValidator.validate(FROM, TO, UP_TO, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("rows");
    }

    @Test
    void theWindowMustBeWholeUtcDays() {
        assertThatThrownBy(() -> ReservationsWriteValidator.validate(Instant.parse("2026-10-12T10:00:00Z"), TO, UP_TO,
                List.of())).hasMessageContaining("00:00");
        assertThatThrownBy(() -> ReservationsWriteValidator.validate(FROM, Instant.parse("2026-10-14T00:00:01Z"), UP_TO,
                List.of())).hasMessageContaining("00:00");
        assertThatThrownBy(() -> ReservationsWriteValidator.validate(TO, FROM, UP_TO, List.of()))
                .hasMessageContaining("anterior");
        assertThatThrownBy(() -> ReservationsWriteValidator.validate(FROM, TO, null, List.of()))
                .hasMessageContaining("dataUpTo");
    }

    @Test
    void theDayMustBeInsideTheWindowWhichIsOpenOnTheRight() {
        assertThat(one(row(LocalDate.parse("2026-10-12"), "a", "BIKE", 1, 0, 0, 0))).hasSize(1);
        assertThatThrownBy(() -> one(row(LocalDate.parse("2026-10-14"), "a", "BIKE", 1, 0, 0, 0)))
                .hasMessageContaining("fuera");
        assertThatThrownBy(() -> one(row(LocalDate.parse("2026-10-11"), "a", "BIKE", 1, 0, 0, 0)))
                .hasMessageContaining("fuera");
        assertThatThrownBy(() -> one(row(null, "a", "BIKE", 1, 0, 0, 0))).hasMessageContaining("day");
    }

    @Test
    void zoneAndTypeAreChecked() {
        assertThatThrownBy(() -> one(row(DAY, " ", "BIKE", 1, 0, 0, 0))).hasMessageContaining("zoneId");
        assertThatThrownBy(() -> one(row(DAY, "a", "CAR", 1, 0, 0, 0))).hasMessageContaining("vehicleType");
        assertThat(one(row(DAY, "a", "UNKNOWN", 1, 0, 0, 0))).hasSize(1);
    }

    @Test
    void countsAreMandatoryNotNegativeAndTheOutcomesNeverExceedTheCreated() {
        assertThatThrownBy(() -> one(new ReservationRowRequest(DAY, "a", "BIKE", 1, null, 0, 0)))
                .hasMessageContaining("faltan");
        assertThatThrownBy(() -> one(row(DAY, "a", "BIKE", 1, -1, 0, 0))).hasMessageContaining("negativas");
        assertThatThrownBy(() -> one(row(DAY, "a", "BIKE", 5, 3, 2, 1))).hasMessageContaining("superar");
        assertThat(one(row(DAY, "a", "BIKE", 6, 3, 2, 1))).hasSize(1);
    }

    @Test
    void aRepeatedKeyIsRejected() {
        assertThatThrownBy(() -> ReservationsWriteValidator.validate(FROM, TO, UP_TO,
                List.of(row(DAY, "a", "BIKE", 1, 0, 0, 0), row(DAY, "a", "BIKE", 2, 0, 0, 0))))
                .hasMessageContaining("repite");
    }

    @Test
    void pendingAndTheExpiredRateAreDerived() {
        ReservationRow row = new ReservationRow(DAY, "a", "SCOOTER", 20, 12, 3, 4);

        assertThat(row.pending()).isEqualTo(1);
        assertThat(row.expiredRate()).isEqualTo(new BigDecimal("0.2"));
        assertThat(new ReservationRow(DAY, "a", "BIKE", 3, 0, 0, 1).expiredRate()).isEqualTo(new BigDecimal("0.3333"));
        assertThat(new ReservationRow(DAY, "a", "BIKE", 0, 0, 0, 0).expiredRate()).isEqualTo(BigDecimal.ZERO);
    }

    private static List<ReservationRow> one(ReservationRowRequest row) {
        return ReservationsWriteValidator.validate(FROM, TO, UP_TO, List.of(row));
    }

    private static ReservationRowRequest row(LocalDate day, String zone, String type, int created, int used,
            int cancelled, int expired) {
        return new ReservationRowRequest(day, zone, type, created, used, cancelled, expired);
    }
}
