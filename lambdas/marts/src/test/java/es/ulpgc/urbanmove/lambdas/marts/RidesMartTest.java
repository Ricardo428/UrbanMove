package es.ulpgc.urbanmove.lambdas.marts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class RidesMartTest {

    private static final Instant NOW = Instant.parse("2026-11-20T10:07:00Z");

    private final InMemoryLakeReader lake = new InMemoryLakeReader();
    private final RidesMart mart = new RidesMart();

    @Test
    void theWindowGoesFromTheStartOfTheLookbackToTheEndOfTheCurrentHour() {
        MartPayload payload = mart.build(lake, NOW, 2);

        assertThat(payload.windowFrom()).isEqualTo(Instant.parse("2026-11-19T00:00:00Z"));
        assertThat(payload.windowTo()).isEqualTo(Instant.parse("2026-11-20T11:00:00Z"));
        assertThat(payload.rows()).isEmpty();
    }

    @Test
    void addsUpRidesDurationAndCostPerHourRouteAndType() {
        lake.addRide("2026-11-20", "r-1", "centro", "norte", "SCOOTER", "2026-11-20T09:05:00Z", 20, "2.50");
        lake.addRide("2026-11-20", "r-2", "centro", "norte", "SCOOTER", "2026-11-20T09:59:59Z", 31, "4.10");
        lake.addRide("2026-11-20", "r-3", "centro", "norte", "BIKE", "2026-11-20T09:30:00Z", 10, "1.00");
        lake.addRide("2026-11-20", "r-4", "norte", "centro", "SCOOTER", "2026-11-20T10:00:00Z", 15, "0.10");

        List<ObjectNode> rows = mart.build(lake, NOW, 1).rows();

        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).toString()).isEqualTo("{\"bucketStart\":\"2026-11-20T09:00:00Z\","
                + "\"originZoneId\":\"centro\",\"destinationZoneId\":\"norte\",\"vehicleType\":\"BIKE\",\"rides\":1,"
                + "\"totalDurationMinutes\":10,\"totalCost\":1.00}");
        assertThat(rows.get(1).toString()).isEqualTo("{\"bucketStart\":\"2026-11-20T09:00:00Z\","
                + "\"originZoneId\":\"centro\",\"destinationZoneId\":\"norte\",\"vehicleType\":\"SCOOTER\",\"rides\":2,"
                + "\"totalDurationMinutes\":51,\"totalCost\":6.60}");
        assertThat(rows.get(2).get("bucketStart").asText()).isEqualTo("2026-11-20T10:00:00Z");
    }

    @Test
    void costsAreAddedWithoutFloatingPointError() {
        for (int i = 0; i < 10; i++) {
            lake.addRide("2026-11-20", "r-" + i, "centro", "norte", "BIKE", "2026-11-20T09:05:00Z", 1, "0.10");
        }

        assertThat(mart.build(lake, NOW, 1).rows().get(0).get("totalCost").decimalValue().toPlainString())
                .isEqualTo("1.00");
    }

    @Test
    void ridesOutsideTheWindowAreIgnoredAndCounted() {
        lake.addRide("2026-11-20", "r-1", "centro", "norte", "BIKE", "2026-11-20T11:30:00Z", 10, "1.00");
        lake.addRide("2026-11-20", "r-2", "centro", "norte", "BIKE", "2026-11-20T10:30:00Z", 10, "1.00");

        MartPayload payload = mart.build(lake, NOW, 1);

        assertThat(payload.rows()).hasSize(1);
        assertThat(payload.ignored()).isEqualTo(1);
    }

    @Test
    void readsEveryDayOfTheLookbackAndNoMore() {
        lake.addRide("2026-11-18", "r-1", "centro", "norte", "BIKE", "2026-11-18T23:00:00Z", 10, "1.00");
        lake.addRide("2026-11-19", "r-2", "centro", "norte", "BIKE", "2026-11-19T23:00:00Z", 10, "1.00");
        lake.addRide("2026-11-20", "r-3", "centro", "norte", "BIKE", "2026-11-20T01:00:00Z", 10, "1.00");

        assertThat(mart.build(lake, NOW, 2).rows()).hasSize(2);
        assertThat(mart.build(lake, NOW, 1).rows()).hasSize(1);
    }

    @Test
    void badFactsFailTheBuildInsteadOfBeingSkipped() {
        lake.addRide("2026-11-20", "r-1", "centro", "norte", "HOVERBOARD", "2026-11-20T09:05:00Z", 10, "1.00");
        assertThatThrownBy(() -> mart.build(lake, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HOVERBOARD");

        InMemoryLakeReader negative = new InMemoryLakeReader();
        negative.addRide("2026-11-20", "r-2", "centro", "norte", "BIKE", "2026-11-20T09:05:00Z", -5, "1.00");
        assertThatThrownBy(() -> mart.build(negative, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("negativos");

        InMemoryLakeReader nan = new InMemoryLakeReader();
        nan.addRide("2026-11-20", "r-3", "centro", "norte", "BIKE", "2026-11-20T09:05:00Z", 5, "caro");
        assertThatThrownBy(() -> mart.build(nan, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cost");
    }
}
