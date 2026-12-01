package es.ulpgc.urbanmove.lambdas.marts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class OperationsMartTest {

    private static final Instant NOW = Instant.parse("2026-11-20T10:07:00Z");

    private final InMemoryLakeReader lake = new InMemoryLakeReader();
    private final OperationsMart mart = new OperationsMart();

    @Test
    void theWindowIsWholeDaysFromTheStartOfTheLookbackToTheEndOfToday() {
        MartPayload payload = mart.build(lake, NOW, 2);

        assertThat(payload.windowFrom()).isEqualTo(Instant.parse("2026-11-19T00:00:00Z"));
        assertThat(payload.windowTo()).isEqualTo(Instant.parse("2026-11-21T00:00:00Z"));
        assertThat(payload.rows()).isEmpty();
    }

    @Test
    void countsHotspotsAndOrdersPerDayZoneAndType() {
        lake.addOperation("2026-11-20", "HOTSPOT", "centro", "SCOOTER", "2026-11-20T08:00:00Z", null);
        lake.addOperation("2026-11-20", "HOTSPOT", "centro", "SCOOTER", "2026-11-20T09:00:00Z", null);
        lake.addOperation("2026-11-20", "CREATED", "centro", "SCOOTER", "2026-11-20T08:00:03Z", null);
        lake.addOperation("2026-11-20", "COMPLETED", "centro", "SCOOTER", "2026-11-20T09:30:03Z", 90);
        lake.addOperation("2026-11-20", "COMPLETED", "centro", "SCOOTER", "2026-11-20T10:00:00Z", 30);
        lake.addOperation("2026-11-20", "CREATED", "norte", "BIKE", "2026-11-20T08:30:00Z", null);

        List<ObjectNode> rows = mart.build(lake, NOW, 1).rows();

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).toString()).isEqualTo("{\"day\":\"2026-11-20\",\"zoneId\":\"centro\","
                + "\"vehicleType\":\"SCOOTER\",\"hotspots\":2,\"ordersCreated\":1,\"ordersCompleted\":2,"
                + "\"completedTimed\":2,\"delayMinutes\":120}");
        assertThat(rows.get(1).toString()).isEqualTo("{\"day\":\"2026-11-20\",\"zoneId\":\"norte\","
                + "\"vehicleType\":\"BIKE\",\"hotspots\":0,\"ordersCreated\":1,\"ordersCompleted\":0,"
                + "\"completedTimed\":0,\"delayMinutes\":0}");
    }

    @Test
    void aCompletionWithoutDelayCountsAsCompletedButNotAsTimed() {
        lake.addOperation("2026-11-20", "COMPLETED", "centro", "UNKNOWN", "2026-11-20T11:35:00Z", null);
        lake.addOperation("2026-11-20", "COMPLETED", "centro", "UNKNOWN", "2026-11-20T12:35:00Z", 120);

        ObjectNode row = mart.build(lake, NOW, 1).rows().get(0);

        assertThat(row.get("ordersCompleted").asInt()).isEqualTo(2);
        assertThat(row.get("completedTimed").asInt()).isEqualTo(1);
        assertThat(row.get("delayMinutes").asInt()).isEqualTo(120);
    }

    @Test
    void readsEveryDayOfTheLookbackAndNoMore() {
        lake.addOperation("2026-11-18", "HOTSPOT", "centro", "BIKE", "2026-11-18T10:00:00Z", null);
        lake.addOperation("2026-11-19", "HOTSPOT", "centro", "BIKE", "2026-11-19T10:00:00Z", null);
        lake.addOperation("2026-11-20", "HOTSPOT", "centro", "BIKE", "2026-11-20T10:00:00Z", null);

        assertThat(mart.build(lake, NOW, 1).rows()).hasSize(1);
        assertThat(mart.build(lake, NOW, 2).rows()).hasSize(2);
        assertThat(mart.build(lake, NOW, 3).rows()).hasSize(3);
    }

    @Test
    void aFactOutsideTheWindowIsIgnoredAndCounted() {
        lake.addOperation("2026-11-20", "HOTSPOT", "centro", "BIKE", "2026-11-21T00:00:00Z", null);

        MartPayload payload = mart.build(lake, NOW, 1);

        assertThat(payload.rows()).isEmpty();
        assertThat(payload.ignored()).isEqualTo(1);
    }

    @Test
    void factsTheMartDoesNotUnderstandFailTheBuild() {
        lake.addOperation("2026-11-20", "HOTSPOT", "centro", "CAR", "2026-11-20T10:00:00Z", null);
        assertThatThrownBy(() -> mart.build(lake, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CAR");

        InMemoryLakeReader other = new InMemoryLakeReader();
        other.addOperation("2026-11-20", "TELEPORT", "centro", "BIKE", "2026-11-20T10:00:00Z", null);
        assertThatThrownBy(() -> mart.build(other, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("kind");

        InMemoryLakeReader negative = new InMemoryLakeReader();
        negative.addOperation("2026-11-20", "COMPLETED", "centro", "BIKE", "2026-11-20T10:00:00Z", -5);
        assertThatThrownBy(() -> mart.build(negative, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("negativo");

        InMemoryLakeReader blank = new InMemoryLakeReader();
        blank.addOperation("2026-11-20", "HOTSPOT", " ", "BIKE", "2026-11-20T10:00:00Z", null);
        assertThatThrownBy(() -> mart.build(blank, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("zoneId");
    }
}
