package es.ulpgc.urbanmove.analytics.demand;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DemandWriteValidatorTest {

    private static final Instant FROM = Instant.parse("2026-10-13T15:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-13T16:00:00Z");
    private static final Instant UP_TO = Instant.parse("2026-10-13T15:59:40Z");

    @Test
    void validRowsBecomeDemandRows() {
        List<DemandRow> rows = DemandWriteValidator.validate(FROM, TO, UP_TO, List.of(
                row("2026-10-13T15:00:00Z", "zone-centro", "SCOOTER", 8, 6),
                row("2026-10-13T15:45:00Z", "zone-centro", "UNKNOWN", 1, 0)));

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).requests()).isEqualTo(14);
    }

    @Test
    void aWindowWithoutDemandIsValidAndMeansDeleteTheWindow() {
        assertThat(DemandWriteValidator.validate(FROM, TO, UP_TO, List.of())).isEmpty();
    }

    @Test
    void theWindowIsClosedOnTheLeftAndOpenOnTheRight() {
        assertThat(DemandWriteValidator.validate(FROM, TO, UP_TO,
                List.of(row("2026-10-13T15:00:00Z", "z", "BIKE", 1, 0)))).hasSize(1);
        rejects(List.of(row("2026-10-13T16:00:00Z", "z", "BIKE", 1, 0)));
        rejects(List.of(row("2026-10-13T14:45:00Z", "z", "BIKE", 1, 0)));
    }

    @Test
    void aBucketThatIsNotOnAQuarterHourIsRejected() {
        rejects(List.of(row("2026-10-13T15:10:00Z", "z", "BIKE", 1, 0)));
        rejects(List.of(row("2026-10-13T15:15:30Z", "z", "BIKE", 1, 0)));
    }

    @Test
    void invalidFieldsAreRejected() {
        rejects(List.of(row("2026-10-13T15:00:00Z", " ", "BIKE", 1, 0)));
        rejects(List.of(row("2026-10-13T15:00:00Z", "z", "CAR", 1, 0)));
        rejects(List.of(row("2026-10-13T15:00:00Z", "z", null, 1, 0)));
        rejects(List.of(row("2026-10-13T15:00:00Z", "z", "BIKE", -1, 0)));
        rejects(List.of(row("2026-10-13T15:00:00Z", "z", "BIKE", null, 0)));
        rejects(List.of(row(null, "z", "BIKE", 1, 0)));
    }

    @Test
    void twoRowsWithTheSameKeyAreRejected() {
        rejects(List.of(row("2026-10-13T15:00:00Z", "z", "BIKE", 1, 0),
                row("2026-10-13T15:00:00Z", "z", "BIKE", 2, 0)));
    }

    @Test
    void theWindowAndTheCutoffAreMandatory() {
        assertThatThrownBy(() -> DemandWriteValidator.validate(TO, FROM, UP_TO, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DemandWriteValidator.validate(FROM, FROM, UP_TO, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DemandWriteValidator.validate(null, TO, UP_TO, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DemandWriteValidator.validate(FROM, TO, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DemandWriteValidator.validate(FROM, TO, UP_TO, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void atMost5000RowsPerRequest() {
        List<DemandRowRequest> rows = new ArrayList<>();
        for (int i = 0; i < DemandWriteValidator.MAX_ROWS; i++) {
            rows.add(row("2026-10-13T15:00:00Z", "zone-" + i, "BIKE", 1, 0));
        }
        assertThat(DemandWriteValidator.validate(FROM, TO, UP_TO, rows)).hasSize(5000);

        rows.add(row("2026-10-13T15:00:00Z", "one-more", "BIKE", 1, 0));
        rejects(rows);
    }

    private static void rejects(List<DemandRowRequest> rows) {
        assertThatThrownBy(() -> DemandWriteValidator.validate(FROM, TO, UP_TO, rows))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static DemandRowRequest row(String bucket, String zone, String type, Integer reservations,
            Integer rides) {
        return new DemandRowRequest(bucket == null ? null : Instant.parse(bucket), zone, type, reservations, rides);
    }
}
