package es.ulpgc.urbanmove.lambdas.refinement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DayRangeTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T00:30:00Z"), ZoneOffset.UTC);

    @Test
    void withoutDatesItCoversTheLastDaysIncludingToday() {
        DayRange range = DayRange.of(Map.of(), CLOCK, 2);

        assertThat(range.from()).isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(range.to()).isEqualTo(LocalDate.parse("2026-11-29"));
        assertThat(range.days()).hasSize(2);
    }

    @Test
    void aManualInvocationChoosesItsOwnRangeAndToDefaultsToToday() {
        DayRange range = DayRange.of(Map.of("fromDate", "2026-11-20"), CLOCK, 2);
        assertThat(range.days()).hasSize(10);

        DayRange closed = DayRange.of(Map.of("fromDate", "2026-11-20", "toDate", "2026-11-22"), CLOCK, 2);
        assertThat(closed.to()).isEqualTo(LocalDate.parse("2026-11-22"));
    }

    @Test
    void invalidRangesAreRejected() {
        assertThatThrownBy(() -> DayRange.of(Map.of("fromDate", "ayer"), CLOCK, 2))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("AAAA-MM-DD");
        assertThatThrownBy(() -> DayRange.of(Map.of("fromDate", "2026-11-25", "toDate", "2026-11-20"), CLOCK, 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DayRange.of(Map.of("fromDate", "2026-01-01"), CLOCK, 2))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("31");
    }

    @Test
    void exactlyThirtyOneDaysIsAllowed() {
        DayRange range = new DayRange(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31"));

        assertThat(range.days()).hasSize(31);
        assertThat(range.contains(LocalDate.parse("2026-10-31"))).isTrue();
        assertThat(range.contains(LocalDate.parse("2026-11-01"))).isFalse();
    }
}
