package es.ulpgc.urbanmove.lambdas.marts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class DemandMartTest {

    private static final Instant NOW = Instant.parse("2026-11-20T10:07:00Z");

    private final InMemoryLakeReader lake = new InMemoryLakeReader();
    private final DemandMart mart = new DemandMart();

    @Test
    void theWindowGoesFromTheStartOfTheLookbackToTheEndOfTheCurrentBucket() {
        MartPayload payload = mart.build(lake, NOW, 2);

        assertThat(payload.windowFrom()).isEqualTo(Instant.parse("2026-11-19T00:00:00Z"));
        assertThat(payload.windowTo()).isEqualTo(Instant.parse("2026-11-20T10:15:00Z"));
        assertThat(payload.rows()).isEmpty();
    }

    @Test
    void aggregatesRequestsPerBucketZoneAndType() {
        lake.addDemand("2026-11-20", "res-1", "RESERVATION", "centro", "BIKE", "2026-11-20T09:01:00Z");
        lake.addDemand("2026-11-20", "res-2", "RESERVATION", "centro", "BIKE", "2026-11-20T09:14:59Z");
        lake.addDemand("2026-11-20", "ride-3", "RIDE", "centro", "BIKE", "2026-11-20T09:10:00Z");
        lake.addDemand("2026-11-20", "res-4", "RESERVATION", "centro", "BIKE", "2026-11-20T09:15:00Z");
        lake.addDemand("2026-11-20", "ride-5", "RIDE", "norte", "SCOOTER", "2026-11-20T09:20:00Z");
        lake.addDemand("2026-11-20", "res-6", "RESERVATION", "norte", "UNKNOWN", "2026-11-20T09:20:00Z");

        List<ObjectNode> rows = mart.build(lake, NOW, 1).rows();

        assertThat(rows).hasSize(4);
        assertThat(rows.get(0).toString()).isEqualTo("{\"bucketStart\":\"2026-11-20T09:00:00Z\",\"zoneId\":\"centro\","
                + "\"vehicleType\":\"BIKE\",\"reservations\":2,\"ridesWithoutReservation\":1}");
        assertThat(rows.get(1).toString()).isEqualTo("{\"bucketStart\":\"2026-11-20T09:15:00Z\",\"zoneId\":\"centro\","
                + "\"vehicleType\":\"BIKE\",\"reservations\":1,\"ridesWithoutReservation\":0}");
        assertThat(rows.get(2).toString()).isEqualTo("{\"bucketStart\":\"2026-11-20T09:15:00Z\",\"zoneId\":\"norte\","
                + "\"vehicleType\":\"SCOOTER\",\"reservations\":0,\"ridesWithoutReservation\":1}");
        assertThat(rows.get(3).toString()).contains("\"vehicleType\":\"UNKNOWN\"");
    }

    @Test
    void readsEveryDayOfTheLookbackAndNoMore() {
        lake.addDemand("2026-11-18", "res-1", "RESERVATION", "centro", "BIKE", "2026-11-18T23:59:00Z");
        lake.addDemand("2026-11-19", "res-2", "RESERVATION", "centro", "BIKE", "2026-11-19T00:00:00Z");
        lake.addDemand("2026-11-20", "res-3", "RESERVATION", "centro", "BIKE", "2026-11-20T00:00:00Z");

        assertThat(mart.build(lake, NOW, 2).rows()).hasSize(2);
        assertThat(mart.build(lake, NOW, 3).rows()).hasSize(3);
        assertThat(mart.build(lake, NOW, 1).rows()).hasSize(1);
    }

    @Test
    void factsOutsideTheWindowAreIgnoredAndCounted() {
        // Un hecho con la hora por delante del reloj (desfase entre máquinas) no cabe en la ventana.
        lake.addDemand("2026-11-20", "res-1", "RESERVATION", "centro", "BIKE", "2026-11-20T10:30:00Z");
        lake.addDemand("2026-11-20", "res-2", "RESERVATION", "centro", "BIKE", "2026-11-20T10:00:00Z");

        MartPayload payload = mart.build(lake, NOW, 1);

        assertThat(payload.rows()).hasSize(1);
        assertThat(payload.ignored()).isEqualTo(1);
    }

    @Test
    void theSameCuratedAlwaysGivesTheSameRows() {
        lake.addDemand("2026-11-20", "res-2", "RESERVATION", "norte", "BIKE", "2026-11-20T09:20:00Z");
        lake.addDemand("2026-11-20", "res-1", "RESERVATION", "centro", "BIKE", "2026-11-20T09:01:00Z");

        assertThat(mart.build(lake, NOW, 1).rows().toString()).isEqualTo(mart.build(lake, NOW, 1).rows().toString());
        assertThat(mart.build(lake, NOW, 1).rows().get(0).get("zoneId").asText()).isEqualTo("centro");
    }

    @Test
    void withMoreRowsThanAPutAllowsTheOldestBucketsAreLeftOutAndTheWindowShrinks() {
        for (int bucket = 0; bucket < 3; bucket++) {
            for (int zone = 0; zone < 2500; zone++) {
                lake.addDemand("2026-11-20", "r-" + bucket + "-" + zone, "RESERVATION", "z" + zone, "BIKE",
                        String.format("2026-11-20T%02d:00:00Z", 7 + bucket));
            }
        }

        MartPayload payload = mart.build(lake, Instant.parse("2026-11-20T10:07:00Z"), 1);

        assertThat(payload.rows()).hasSize(5000);
        assertThat(payload.windowFrom()).isEqualTo(Instant.parse("2026-11-20T08:00:00Z"));
        assertThat(payload.rows().get(0).get("bucketStart").asText()).isEqualTo("2026-11-20T08:00:00Z");
    }

    @Test
    void aFactTheMartDoesNotUnderstandFailsTheBuildInsteadOfBeingSkipped() {
        lake.addDemand("2026-11-20", "x-1", "TELEPORT", "centro", "BIKE", "2026-11-20T09:01:00Z");
        assertThatThrownBy(() -> mart.build(lake, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("kind");

        InMemoryLakeReader other = new InMemoryLakeReader();
        other.addDemand("2026-11-20", "x-2", "RIDE", "centro", "HOVERBOARD", "2026-11-20T09:01:00Z");
        assertThatThrownBy(() -> mart.build(other, NOW, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HOVERBOARD");

        InMemoryLakeReader broken = new InMemoryLakeReader();
        broken.objects.put("curated/domain=demand/event_date=2026-11-20/requests.jsonl", "no es json\n");
        assertThatThrownBy(() -> mart.build(broken, NOW, 1)).isInstanceOf(IllegalStateException.class);
    }
}
