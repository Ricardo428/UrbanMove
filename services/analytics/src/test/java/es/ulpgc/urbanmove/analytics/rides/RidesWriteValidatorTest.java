package es.ulpgc.urbanmove.analytics.rides;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RidesWriteValidatorTest {

    private static final Instant FROM = Instant.parse("2026-10-13T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-14T00:00:00Z");
    private static final Instant UP_TO = Instant.parse("2026-10-13T15:59:40Z");
    private static final Instant NINE = Instant.parse("2026-10-13T09:00:00Z");

    @Test
    void validRowsBecomeRows() {
        List<RideRow> rows = RidesWriteValidator.validate(FROM, TO, UP_TO, List.of(row(NINE, "a", "b", "BIKE", 2, 30L,
                "5.50")));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).totalCost()).isEqualTo(new BigDecimal("5.50"));
    }

    @Test
    void anEmptyListIsValidButAMissingOneIsNot() {
        assertThat(RidesWriteValidator.validate(FROM, TO, UP_TO, List.of())).isEmpty();
        assertThatThrownBy(() -> RidesWriteValidator.validate(FROM, TO, UP_TO, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("rows");
    }

    @Test
    void theWindowAndTheWatermarkAreMandatory() {
        assertThatThrownBy(() -> RidesWriteValidator.validate(null, TO, UP_TO, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RidesWriteValidator.validate(TO, FROM, UP_TO, List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("anterior");
        assertThatThrownBy(() -> RidesWriteValidator.validate(FROM, TO, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("dataUpTo");
    }

    @Test
    void bucketsMustBeWholeHoursInsideTheWindow() {
        assertThatThrownBy(() -> one(row(Instant.parse("2026-10-13T09:15:00Z"), "a", "b", "BIKE", 1, 1L, "1.00")))
                .hasMessageContaining("hora");
        assertThatThrownBy(() -> one(row(TO, "a", "b", "BIKE", 1, 1L, "1.00"))).hasMessageContaining("fuera");
        assertThatThrownBy(() -> one(row(FROM.minusSeconds(3600), "a", "b", "BIKE", 1, 1L, "1.00")))
                .hasMessageContaining("fuera");
        assertThat(one(row(FROM, "a", "b", "BIKE", 1, 1L, "1.00"))).hasSize(1);
    }

    @Test
    void zonesAndTypeAreChecked() {
        assertThatThrownBy(() -> one(row(NINE, null, "b", "BIKE", 1, 1L, "1.00"))).hasMessageContaining("originZoneId");
        assertThatThrownBy(() -> one(row(NINE, "a", " ", "BIKE", 1, 1L, "1.00")))
                .hasMessageContaining("destinationZoneId");
        assertThatThrownBy(() -> one(row(NINE, "a", "b", "HOVERBOARD", 1, 1L, "1.00")))
                .hasMessageContaining("vehicleType");
        assertThat(one(row(NINE, "a", "b", "UNKNOWN", 1, 1L, "1.00"))).hasSize(1);
    }

    @Test
    void measuresAreMandatoryNotNegativeAndTheCostHasTwoDecimalsAtMost() {
        assertThatThrownBy(() -> one(new RideRowRequest(NINE, "a", "b", "BIKE", null, 1L, BigDecimal.ONE)))
                .hasMessageContaining("faltan");
        assertThatThrownBy(() -> one(row(NINE, "a", "b", "BIKE", -1, 1L, "1.00"))).hasMessageContaining("negativos");
        assertThatThrownBy(() -> one(row(NINE, "a", "b", "BIKE", 1, -1L, "1.00"))).hasMessageContaining("negativos");
        assertThatThrownBy(() -> one(row(NINE, "a", "b", "BIKE", 1, 1L, "-0.01"))).hasMessageContaining("negativos");
        assertThatThrownBy(() -> one(row(NINE, "a", "b", "BIKE", 1, 1L, "1.005"))).hasMessageContaining("decimales");
        assertThat(one(row(NINE, "a", "b", "BIKE", 1, 1L, "1.500"))).hasSize(1);
    }

    @Test
    void aRepeatedKeyIsRejectedButTheSameBucketWithAnotherRouteIsFine() {
        assertThatThrownBy(() -> RidesWriteValidator.validate(FROM, TO, UP_TO, List.of(
                row(NINE, "a", "b", "BIKE", 1, 1L, "1.00"), row(NINE, "a", "b", "BIKE", 2, 2L, "2.00"))))
                .hasMessageContaining("repite");
        assertThat(RidesWriteValidator.validate(FROM, TO, UP_TO, List.of(
                row(NINE, "a", "b", "BIKE", 1, 1L, "1.00"), row(NINE, "b", "a", "BIKE", 2, 2L, "2.00")))).hasSize(2);
    }

    @Test
    void moreThanFiveThousandRowsAreRejected() {
        List<RideRowRequest> rows = new ArrayList<>();
        for (int i = 0; i <= RidesWriteValidator.MAX_ROWS; i++) {
            rows.add(row(NINE, "a" + i, "b", "BIKE", 1, 1L, "1.00"));
        }

        assertThatThrownBy(() -> RidesWriteValidator.validate(FROM, TO, UP_TO, rows)).hasMessageContaining("5000");
    }

    @Test
    void theAverageDurationIsDerivedWithOneDecimal() {
        assertThat(new RideRow(NINE, "a", "b", "BIKE", 3, 82L, BigDecimal.ONE).avgDurationMinutes())
                .isEqualTo(new BigDecimal("27.3"));
        assertThat(new RideRow(NINE, "a", "b", "BIKE", 0, 0L, BigDecimal.ZERO).avgDurationMinutes())
                .isEqualTo(new BigDecimal("0.0"));
    }

    private static List<RideRow> one(RideRowRequest row) {
        return RidesWriteValidator.validate(FROM, TO, UP_TO, List.of(row));
    }

    private static RideRowRequest row(Instant bucket, String origin, String destination, String type, int rides,
            long duration, String cost) {
        return new RideRowRequest(bucket, origin, destination, type, rides, duration, new BigDecimal(cost));
    }
}
