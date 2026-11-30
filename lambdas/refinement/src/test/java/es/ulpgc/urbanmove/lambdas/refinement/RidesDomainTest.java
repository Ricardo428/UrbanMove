package es.ulpgc.urbanmove.lambdas.refinement;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.VehicleType;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RidesDomainTest {

    private static final DayRange NOV_20 = new DayRange(LocalDate.parse("2026-11-20"), LocalDate.parse("2026-11-20"));
    private static final String FINISHED = "curated/domain=rides/event_date=2026-11-20/finished.jsonl";

    private final InMemoryLakeStore store = new InMemoryLakeStore();
    private final RefinementJob job = new RefinementJob(store, RefinementJob.defaultDomains(),
            Clock.fixed(Instant.parse("2026-11-20T12:00:00Z"), ZoneOffset.UTC));

    @Test
    void oneFactPerFinishedRideWithTheTypeOfItsStart() {
        TestEvents.putRaw(store, TestEvents.started("ride-1", null, "centro", VehicleType.SCOOTER,
                Instant.parse("2026-11-20T09:00:00Z")));
        TestEvents.putRaw(store, TestEvents.finished("ride-1", "centro", "norte", Instant.parse("2026-11-20T09:27:00Z"),
                27, "4.50"));

        job.run(NOV_20, message -> { });

        List<JsonNode> rows = rows(FINISHED);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).toString()).isEqualTo("{\"rideId\":\"ride-1\",\"originZoneId\":\"centro\","
                + "\"destinationZoneId\":\"norte\",\"vehicleType\":\"SCOOTER\",\"endTime\":\"2026-11-20T09:27:00Z\","
                + "\"durationMinutes\":27,\"cost\":\"4.5\"}");
    }

    @Test
    void aRideThatCrossesMidnightTakesItsTypeFromTheDayBefore() {
        TestEvents.putRaw(store, TestEvents.started("ride-1", null, "centro", VehicleType.BIKE,
                Instant.parse("2026-11-19T23:50:00Z")));
        TestEvents.putRaw(store, TestEvents.finished("ride-1", "centro", "norte", Instant.parse("2026-11-20T00:10:00Z"),
                20, "2.00"));

        job.run(NOV_20, message -> { });

        assertThat(rows(FINISHED).get(0).get("vehicleType").asText()).isEqualTo("BIKE");
    }

    @Test
    void aRideWithoutItsStartOrWithAnOldStartIsUnknown() {
        TestEvents.putRaw(store, TestEvents.finished("ride-1", "centro", "norte", Instant.parse("2026-11-20T09:27:00Z"),
                27, "4.50"));
        TestEvents.putRaw(store, TestEvents.started("ride-2", null, "centro", null, Instant.parse("2026-11-20T09:00:00Z")));
        TestEvents.putRaw(store, TestEvents.finished("ride-2", "centro", "norte", Instant.parse("2026-11-20T09:30:00Z"),
                30, "5.00"));

        job.run(NOV_20, message -> { });

        assertThat(rows(FINISHED).get(0).get("vehicleType").asText()).isEqualTo("UNKNOWN");
        assertThat(rows(FINISHED).get(1).get("vehicleType").asText()).isEqualTo("UNKNOWN");
    }

    @Test
    void theSameRideFinishedTwiceCountsOnce() {
        TestEvents.putRaw(store, TestEvents.finished("ride-1", "centro", "norte", Instant.parse("2026-11-20T09:27:00Z"),
                27, "4.50"));
        TestEvents.putRaw(store, TestEvents.finished("ride-1", "centro", "norte", Instant.parse("2026-11-20T09:28:00Z"),
                28, "4.60"));

        job.run(NOV_20, message -> { });

        assertThat(rows(FINISHED)).hasSize(1);
        assertThat(rows(FINISHED).get(0).get("durationMinutes").asInt()).isEqualTo(27);
    }

    @Test
    void aFinishedRideDoesNotAddDemandAndFactsDoNotCarryTheUser() {
        TestEvents.putRaw(store, TestEvents.finished("ride-1", "centro", "norte", Instant.parse("2026-11-20T09:27:00Z"),
                27, "4.50"));

        job.run(NOV_20, message -> { });

        assertThat(store.keys("curated/domain=demand/")).isEmpty();
        assertThat(store.read(FINISHED)).doesNotContain("userId").doesNotContain("u-1").doesNotContain("v-1");
    }

    private List<JsonNode> rows(String key) {
        List<JsonNode> rows = new ArrayList<>();
        for (String line : store.read(key).split("\n")) {
            try {
                rows.add(EventJson.mapper().readTree(line));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return rows;
    }
}
