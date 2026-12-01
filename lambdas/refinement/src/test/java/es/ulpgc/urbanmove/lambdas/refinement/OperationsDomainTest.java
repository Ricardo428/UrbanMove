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

class OperationsDomainTest {

    private static final DayRange NOV_20 = new DayRange(LocalDate.parse("2026-11-20"), LocalDate.parse("2026-11-20"));
    private static final String FILE = "curated/domain=operations/event_date=2026-11-20/events.jsonl";

    private final InMemoryLakeStore store = new InMemoryLakeStore();
    private final RefinementJob job = new RefinementJob(store, RefinementJob.defaultDomains(),
            Clock.fixed(Instant.parse("2026-11-20T18:00:00Z"), ZoneOffset.UTC));

    @Test
    void oneFactPerHotspotOrderCreatedAndOrderCompletedWithTheDelayOfTheCompletedOne() {
        TestEvents.putRaw(store, TestEvents.hotspot("centro", VehicleType.SCOOTER, Instant.parse("2026-11-20T08:00:00Z")));
        TestEvents.putRaw(store, TestEvents.orderCreated("ro-1", "centro", VehicleType.SCOOTER,
                Instant.parse("2026-11-20T08:00:03Z")));
        TestEvents.putRaw(store, TestEvents.orderCompleted("ro-1", "centro", Instant.parse("2026-11-20T09:30:03Z")));

        job.run(NOV_20, message -> { });

        List<JsonNode> rows = rows(FILE);
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).toString()).isEqualTo(
                "{\"kind\":\"HOTSPOT\",\"zoneId\":\"centro\",\"vehicleType\":\"SCOOTER\",\"at\":\"2026-11-20T08:00:00Z\"}");
        assertThat(rows.get(1).toString()).isEqualTo(
                "{\"kind\":\"CREATED\",\"zoneId\":\"centro\",\"vehicleType\":\"SCOOTER\",\"at\":\"2026-11-20T08:00:03Z\"}");
        assertThat(rows.get(2).toString()).isEqualTo("{\"kind\":\"COMPLETED\",\"zoneId\":\"centro\","
                + "\"vehicleType\":\"SCOOTER\",\"at\":\"2026-11-20T09:30:03Z\",\"delayMinutes\":90}");
    }

    @Test
    void aCompletionTakesItsTypeAndDelayFromACreationOfDaysBeforeEvenIfRawIsGone() {
        String rawKey = TestEvents.putRaw(store, TestEvents.orderCreated("ro-1", "centro", VehicleType.BIKE,
                Instant.parse("2026-11-17T22:00:00Z")));
        job.run(day("2026-11-17"), message -> { });
        TestEvents.putRaw(store, TestEvents.orderCompleted("ro-1", "centro", Instant.parse("2026-11-20T10:00:00Z")));
        // Los días de contexto antiguos se leen de trusted tal como están: raw no hace falta ni se vuelve a refinar.
        store.delete(rawKey);

        job.run(NOV_20, message -> { });

        JsonNode completed = rows(FILE).get(0);
        assertThat(completed.get("vehicleType").asText()).isEqualTo("BIKE");
        // De las 22:00 del 17 a las 10:00 del 20 hay dos días y doce horas.
        assertThat(completed.get("delayMinutes").asInt()).isEqualTo(3600);
    }

    @Test
    void aCompletionWhoseCreationIsOlderThanTheContextOrMissingIsUnknownAndHasNoDelay() {
        TestEvents.putRaw(store, TestEvents.orderCreated("ro-1", "centro", VehicleType.BIKE,
                Instant.parse("2026-11-10T22:00:00Z")));
        job.run(day("2026-11-10"), message -> { });
        TestEvents.putRaw(store, TestEvents.orderCompleted("ro-1", "centro", Instant.parse("2026-11-20T10:00:00Z")));
        TestEvents.putRaw(store, TestEvents.orderCompleted("ro-9", "norte", Instant.parse("2026-11-20T11:00:00Z")));

        job.run(NOV_20, message -> { });

        List<JsonNode> rows = rows(FILE);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).toString()).isEqualTo("{\"kind\":\"COMPLETED\",\"zoneId\":\"centro\","
                + "\"vehicleType\":\"UNKNOWN\",\"at\":\"2026-11-20T10:00:00Z\"}");
        assertThat(rows.get(1).get("zoneId").asText()).isEqualTo("norte");
        assertThat(rows.get(1).has("delayMinutes")).isFalse();
    }

    @Test
    void theSameOrderCreatedOrCompletedTwiceCountsOnce() {
        TestEvents.putRaw(store, TestEvents.orderCreated("ro-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T08:00:00Z")));
        TestEvents.putRaw(store, TestEvents.orderCreated("ro-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T08:00:30Z")));
        TestEvents.putRaw(store, TestEvents.orderCompleted("ro-1", "centro", Instant.parse("2026-11-20T09:00:00Z")));
        TestEvents.putRaw(store, TestEvents.orderCompleted("ro-1", "centro", Instant.parse("2026-11-20T09:00:30Z")));

        job.run(NOV_20, message -> { });

        assertThat(rows(FILE)).hasSize(2);
        assertThat(rows(FILE).get(1).get("delayMinutes").asInt()).isEqualTo(60);
    }

    @Test
    void everyHotspotCountsAndEachFactGoesToTheDayOfItsOwnTime() {
        TestEvents.putRaw(store, TestEvents.hotspot("centro", VehicleType.SCOOTER, Instant.parse("2026-11-20T08:00:00Z")));
        TestEvents.putRaw(store, TestEvents.hotspot("centro", VehicleType.SCOOTER, Instant.parse("2026-11-20T09:00:00Z")));
        TestEvents.putRaw(store, TestEvents.orderCreated("ro-1", "centro", VehicleType.SCOOTER,
                Instant.parse("2026-11-19T23:59:00Z")));
        TestEvents.putRaw(store, TestEvents.orderCompleted("ro-1", "centro", Instant.parse("2026-11-20T00:10:00Z")));

        job.run(new DayRange(LocalDate.parse("2026-11-19"), LocalDate.parse("2026-11-20")), message -> { });

        assertThat(rows("curated/domain=operations/event_date=2026-11-19/events.jsonl")).hasSize(1);
        List<JsonNode> twentieth = rows(FILE);
        assertThat(twentieth).hasSize(3);
        assertThat(twentieth.get(0).get("delayMinutes").asInt()).isEqualTo(11);
    }

    @Test
    void theFactsDoNotCarryTheOrderOrTheVehicles() {
        TestEvents.putRaw(store, TestEvents.orderCreated("ro-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T08:00:00Z")));
        TestEvents.putRaw(store, TestEvents.orderCompleted("ro-1", "centro", Instant.parse("2026-11-20T09:00:00Z")));

        job.run(NOV_20, message -> { });

        assertThat(store.read(FILE)).doesNotContain("ro-1").doesNotContain("v-1").doesNotContain("orderId")
                .doesNotContain("vehicleIds");
    }

    @Test
    void rebuildingTwiceLeavesTheSameFile() {
        TestEvents.putRaw(store, TestEvents.hotspot("centro", VehicleType.SCOOTER, Instant.parse("2026-11-20T08:00:00Z")));
        TestEvents.putRaw(store, TestEvents.orderCreated("ro-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T08:00:00Z")));
        job.run(NOV_20, message -> { });
        String first = store.read(FILE);

        job.run(NOV_20, message -> { });

        assertThat(store.read(FILE)).isEqualTo(first);
    }

    private static DayRange day(String day) {
        return new DayRange(LocalDate.parse(day), LocalDate.parse(day));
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
