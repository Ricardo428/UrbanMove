package es.ulpgc.urbanmove.lambdas.marts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReservationsMartTest {

    private static final Instant NOW = Instant.parse("2026-11-20T10:07:00Z");

    private final InMemoryLakeReader lake = new InMemoryLakeReader();
    private final ReservationsMart mart = new ReservationsMart();

    @Test
    void theWindowIsWholeDaysFromTheStartOfTheLookbackToTheEndOfToday() {
        MartPayload payload = mart.build(lake, NOW, 2);

        assertThat(payload.windowFrom()).isEqualTo(Instant.parse("2026-11-19T00:00:00Z"));
        assertThat(payload.windowTo()).isEqualTo(Instant.parse("2026-11-21T00:00:00Z"));
        assertThat(payload.rows()).isEmpty();
    }

    @Test
    void countsCreatedAndEachOutcomePerDayZoneAndType() {
        lake.addReservation("2026-11-20", "r-1", "centro", "BIKE", "2026-11-20T09:00:00Z", "USED");
        lake.addReservation("2026-11-20", "r-2", "centro", "BIKE", "2026-11-20T09:05:00Z", "EXPIRED");
        lake.addReservation("2026-11-20", "r-3", "centro", "BIKE", "2026-11-20T09:10:00Z", "EXPIRED");
        lake.addReservation("2026-11-20", "r-4", "centro", "BIKE", "2026-11-20T09:15:00Z", "CANCELLED");
        lake.addReservation("2026-11-20", "r-5", "centro", "BIKE", "2026-11-20T09:20:00Z", "PENDING");
        lake.addReservation("2026-11-20", "r-6", "norte", "SCOOTER", "2026-11-20T09:25:00Z", "USED");

        List<ObjectNode> rows = mart.build(lake, NOW, 1).rows();

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).toString()).isEqualTo("{\"day\":\"2026-11-20\",\"zoneId\":\"centro\","
                + "\"vehicleType\":\"BIKE\",\"created\":5,\"used\":1,\"cancelled\":1,\"expired\":2}");
        assertThat(rows.get(1).toString()).isEqualTo("{\"day\":\"2026-11-20\",\"zoneId\":\"norte\","
                + "\"vehicleType\":\"SCOOTER\",\"created\":1,\"used\":1,\"cancelled\":0,\"expired\":0}");
    }

    @Test
    void reservationsAreCountedOnTheDayTheyWereCreated() {
        lake.addReservation("2026-11-19", "r-1", "centro", "BIKE", "2026-11-19T23:58:00Z", "EXPIRED");
        lake.addReservation("2026-11-20", "r-2", "centro", "BIKE", "2026-11-20T00:01:00Z", "USED");

        List<ObjectNode> rows = mart.build(lake, NOW, 2).rows();

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("day").asText()).isEqualTo("2026-11-19");
        assertThat(rows.get(0).get("expired").asInt()).isEqualTo(1);
        assertThat(rows.get(1).get("day").asText()).isEqualTo("2026-11-20");
    }

    @Test
    void readsEveryDayOfTheLookbackAndNoMore() {
        lake.addReservation("2026-11-18", "r-1", "centro", "BIKE", "2026-11-18T10:00:00Z", "USED");
        lake.addReservation("2026-11-19", "r-2", "centro", "BIKE", "2026-11-19T10:00:00Z", "USED");
        lake.addReservation("2026-11-20", "r-3", "centro", "BIKE", "2026-11-20T10:00:00Z", "USED");

        assertThat(mart.build(lake, NOW, 1).rows()).hasSize(1);
        assertThat(mart.build(lake, NOW, 2).rows()).hasSize(2);
        assertThat(mart.build(lake, NOW, 3).rows()).hasSize(3);
    }

    @Test
    void aReservationOutsideTheWindowIsIgnoredAndCounted() {
        lake.addReservation("2026-11-20", "r-1", "centro", "BIKE", "2026-11-21T00:00:00Z", "PENDING");

        MartPayload payload = mart.build(lake, NOW, 1);

        assertThat(payload.rows()).isEmpty();
        assertThat(payload.ignored()).isEqualTo(1);
    }

    @Test
    void anOutcomeTheMartDoesNotUnderstandFailsTheBuild() {
        lake.addReservation("2026-11-20", "r-1", "centro", "BIKE", "2026-11-20T09:00:00Z", "LOST");

        assertThatThrownBy(() -> mart.build(lake, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outcome");
    }
}
