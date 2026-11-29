package es.ulpgc.urbanmove.analytics.demand;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class DemandWindowTest {

    private static final Instant AT_16_07 = Instant.parse("2026-10-13T16:07:30Z");

    @Test
    void theWindowEndsWhereTheCurrentQuarterHourEnds() {
        DemandWindow window = DemandWindow.of(AT_16_07, 60);

        assertThat(window.start()).isEqualTo(Instant.parse("2026-10-13T15:15:00Z"));
        assertThat(window.end()).isEqualTo(Instant.parse("2026-10-13T16:15:00Z"));
    }

    @Test
    void exactlyOnABoundaryTheNewQuarterHourIsTheCurrentOne() {
        DemandWindow window = DemandWindow.of(Instant.parse("2026-10-13T16:15:00Z"), 60);

        assertThat(window.end()).isEqualTo(Instant.parse("2026-10-13T16:30:00Z"));
    }

    @Test
    void minutesAreRoundedUpToWholeQuarterHours() {
        assertThat(DemandWindow.of(AT_16_07, 50).start()).isEqualTo(Instant.parse("2026-10-13T15:15:00Z"));
        assertThat(DemandWindow.of(AT_16_07, 61).start()).isEqualTo(Instant.parse("2026-10-13T15:00:00Z"));
    }

    @Test
    void theSmallestAndTheLargestWindowsAreAllowed() {
        assertThat(DemandWindow.of(AT_16_07, 15).start()).isEqualTo(Instant.parse("2026-10-13T16:00:00Z"));
        assertThat(DemandWindow.of(AT_16_07, 180).start()).isEqualTo(Instant.parse("2026-10-13T13:15:00Z"));
    }

    @Test
    void minutesOutsideTheRangeAreRejected() {
        assertThatThrownBy(() -> DemandWindow.of(AT_16_07, 14))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("windowMinutes debe estar entre 15 y 180");
        assertThatThrownBy(() -> DemandWindow.of(AT_16_07, 181)).isInstanceOf(IllegalArgumentException.class);
    }
}
