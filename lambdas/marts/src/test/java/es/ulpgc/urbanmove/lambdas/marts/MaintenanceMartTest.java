package es.ulpgc.urbanmove.lambdas.marts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class MaintenanceMartTest {

    private static final Instant NOW = Instant.parse("2026-11-20T10:07:00Z");

    private final InMemoryLakeReader lake = new InMemoryLakeReader();
    private final MaintenanceMart mart = new MaintenanceMart();

    @Test
    void theWindowIsWholeDaysFromTheStartOfTheLookbackToTheEndOfToday() {
        MartPayload payload = mart.build(lake, NOW, 2);

        assertThat(payload.windowFrom()).isEqualTo(Instant.parse("2026-11-19T00:00:00Z"));
        assertThat(payload.windowTo()).isEqualTo(Instant.parse("2026-11-21T00:00:00Z"));
        assertThat(payload.rows()).isEmpty();
    }

    @Test
    void countsDetectionsWithdrawalsAndReturnsPerDayAndReason() {
        lake.addMaintenance("2026-11-20", "DETECTED", "BATTERY_LOW", "2026-11-20T08:00:00Z", null);
        lake.addMaintenance("2026-11-20", "DETECTED", "BATTERY_LOW", "2026-11-20T08:01:00Z", null);
        lake.addMaintenance("2026-11-20", "WITHDRAWN", "BATTERY_LOW", "2026-11-20T08:05:00Z", null);
        lake.addMaintenance("2026-11-20", "RETURNED", "BATTERY_LOW", "2026-11-20T11:35:00Z", 210);
        lake.addMaintenance("2026-11-20", "RETURNED", "BATTERY_LOW", "2026-11-20T12:00:00Z", 90);
        lake.addMaintenance("2026-11-20", "WITHDRAWN", "FAULT", "2026-11-20T09:00:00Z", null);

        List<ObjectNode> rows = mart.build(lake, NOW, 1).rows();

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).toString()).isEqualTo("{\"day\":\"2026-11-20\",\"reason\":\"BATTERY_LOW\","
                + "\"detected\":2,\"withdrawn\":1,\"returned\":2,\"returnedTimed\":2,\"outOfServiceMinutes\":300}");
        assertThat(rows.get(1).toString()).isEqualTo("{\"day\":\"2026-11-20\",\"reason\":\"FAULT\","
                + "\"detected\":0,\"withdrawn\":1,\"returned\":0,\"returnedTimed\":0,\"outOfServiceMinutes\":0}");
    }

    @Test
    void aReturnWithoutDurationCountsAsReturnedButNotAsTimed() {
        lake.addMaintenance("2026-11-20", "RETURNED", "UNKNOWN", "2026-11-20T11:35:00Z", null);
        lake.addMaintenance("2026-11-20", "RETURNED", "UNKNOWN", "2026-11-20T12:35:00Z", 120);

        ObjectNode row = mart.build(lake, NOW, 1).rows().get(0);

        assertThat(row.get("returned").asInt()).isEqualTo(2);
        assertThat(row.get("returnedTimed").asInt()).isEqualTo(1);
        assertThat(row.get("outOfServiceMinutes").asInt()).isEqualTo(120);
    }

    @Test
    void readsEveryDayOfTheLookbackAndNoMore() {
        lake.addMaintenance("2026-11-18", "DETECTED", "USAGE", "2026-11-18T10:00:00Z", null);
        lake.addMaintenance("2026-11-19", "DETECTED", "USAGE", "2026-11-19T10:00:00Z", null);
        lake.addMaintenance("2026-11-20", "DETECTED", "USAGE", "2026-11-20T10:00:00Z", null);

        assertThat(mart.build(lake, NOW, 1).rows()).hasSize(1);
        assertThat(mart.build(lake, NOW, 2).rows()).hasSize(2);
        assertThat(mart.build(lake, NOW, 3).rows()).hasSize(3);
    }

    @Test
    void aFactOutsideTheWindowIsIgnoredAndCounted() {
        lake.addMaintenance("2026-11-20", "DETECTED", "USAGE", "2026-11-21T00:00:00Z", null);

        MartPayload payload = mart.build(lake, NOW, 1);

        assertThat(payload.rows()).isEmpty();
        assertThat(payload.ignored()).isEqualTo(1);
    }

    @Test
    void factsTheMartDoesNotUnderstandFailTheBuild() {
        lake.addMaintenance("2026-11-20", "DETECTED", "ROBO", "2026-11-20T10:00:00Z", null);
        assertThatThrownBy(() -> mart.build(lake, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ROBO");

        InMemoryLakeReader other = new InMemoryLakeReader();
        other.addMaintenance("2026-11-20", "TELEPORT", "USAGE", "2026-11-20T10:00:00Z", null);
        assertThatThrownBy(() -> mart.build(other, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("kind");

        InMemoryLakeReader negative = new InMemoryLakeReader();
        negative.addMaintenance("2026-11-20", "RETURNED", "USAGE", "2026-11-20T10:00:00Z", -5);
        assertThatThrownBy(() -> mart.build(negative, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("negativos");
    }
}
