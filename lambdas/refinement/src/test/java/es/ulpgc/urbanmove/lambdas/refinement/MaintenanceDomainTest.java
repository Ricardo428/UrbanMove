package es.ulpgc.urbanmove.lambdas.refinement;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.MaintenanceReason;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MaintenanceDomainTest {

    private static final DayRange NOV_20 = new DayRange(LocalDate.parse("2026-11-20"), LocalDate.parse("2026-11-20"));
    private static final String FILE = "curated/domain=maintenance/event_date=2026-11-20/events.jsonl";

    private final InMemoryLakeStore store = new InMemoryLakeStore();
    private final RefinementJob job = new RefinementJob(store, RefinementJob.defaultDomains(),
            Clock.fixed(Instant.parse("2026-11-20T12:00:00Z"), ZoneOffset.UTC));

    @Test
    void oneFactPerDetectionWithdrawalAndReturnEachOnItsOwnDay() {
        TestEvents.putRaw(store, TestEvents.batteryLow(MaintenanceReason.BATTERY_LOW, Instant.parse("2026-11-20T08:00:00Z")));
        TestEvents.putRaw(store, TestEvents.withdrawn("o-1", MaintenanceReason.BATTERY_LOW,
                Instant.parse("2026-11-20T08:05:00Z")));
        TestEvents.putRaw(store, TestEvents.returned("o-1", Instant.parse("2026-11-20T11:35:00Z")));

        job.run(NOV_20, message -> { });

        List<JsonNode> rows = rows(FILE);
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).toString()).isEqualTo(
                "{\"kind\":\"DETECTED\",\"reason\":\"BATTERY_LOW\",\"at\":\"2026-11-20T08:00:00Z\"}");
        assertThat(rows.get(1).toString()).isEqualTo(
                "{\"kind\":\"WITHDRAWN\",\"reason\":\"BATTERY_LOW\",\"at\":\"2026-11-20T08:05:00Z\"}");
        assertThat(rows.get(2).toString()).isEqualTo("{\"kind\":\"RETURNED\",\"reason\":\"BATTERY_LOW\","
                + "\"at\":\"2026-11-20T11:35:00Z\",\"outOfServiceMinutes\":210}");
    }

    @Test
    void aReturnTakesItsReasonAndDurationFromAWithdrawalOfDaysBeforeEvenIfRawIsGone() {
        String rawKey = TestEvents.putRaw(store, TestEvents.withdrawn("o-1", MaintenanceReason.FAULT,
                Instant.parse("2026-11-17T22:00:00Z")));
        job.run(day("2026-11-17"), message -> { });
        TestEvents.putRaw(store, TestEvents.returned("o-1", Instant.parse("2026-11-20T10:00:00Z")));
        // Los días de contexto antiguos se leen de trusted tal como están: raw no hace falta ni se vuelve a refinar.
        store.delete(rawKey);

        job.run(NOV_20, message -> { });

        JsonNode returned = rows(FILE).get(0);
        assertThat(returned.get("reason").asText()).isEqualTo("FAULT");
        // De las 22:00 del 17 a las 10:00 del 20 hay dos días y doce horas.
        assertThat(returned.get("outOfServiceMinutes").asInt()).isEqualTo(3600);
    }

    @Test
    void aReturnWhoseWithdrawalIsOlderThanTheContextIsUnknownAndHasNoDuration() {
        TestEvents.putRaw(store, TestEvents.withdrawn("o-1", MaintenanceReason.FAULT,
                Instant.parse("2026-11-10T22:00:00Z")));
        job.run(day("2026-11-10"), message -> { });
        TestEvents.putRaw(store, TestEvents.returned("o-1", Instant.parse("2026-11-20T10:00:00Z")));

        job.run(NOV_20, message -> { });

        JsonNode returned = rows(FILE).get(0);
        assertThat(returned.get("reason").asText()).isEqualTo("UNKNOWN");
        assertThat(returned.has("outOfServiceMinutes")).isFalse();
    }

    @Test
    void aReturnWithoutAnyWithdrawalIsUnknown() {
        TestEvents.putRaw(store, TestEvents.returned("o-9", Instant.parse("2026-11-20T10:00:00Z")));

        job.run(NOV_20, message -> { });

        assertThat(rows(FILE).get(0).toString()).isEqualTo(
                "{\"kind\":\"RETURNED\",\"reason\":\"UNKNOWN\",\"at\":\"2026-11-20T10:00:00Z\"}");
    }

    @Test
    void theSameOrderWithdrawnOrReturnedTwiceCountsOnce() {
        TestEvents.putRaw(store, TestEvents.withdrawn("o-1", MaintenanceReason.USAGE, Instant.parse("2026-11-20T08:00:00Z")));
        TestEvents.putRaw(store, TestEvents.withdrawn("o-1", MaintenanceReason.USAGE, Instant.parse("2026-11-20T08:00:30Z")));
        TestEvents.putRaw(store, TestEvents.returned("o-1", Instant.parse("2026-11-20T09:00:00Z")));
        TestEvents.putRaw(store, TestEvents.returned("o-1", Instant.parse("2026-11-20T09:00:30Z")));

        job.run(NOV_20, message -> { });

        assertThat(rows(FILE)).hasSize(2);
        assertThat(rows(FILE).get(1).get("outOfServiceMinutes").asInt()).isEqualTo(60);
    }

    @Test
    void theFactsDoNotCarryTheVehicleOrTheOrder() {
        TestEvents.putRaw(store, TestEvents.batteryLow(MaintenanceReason.USAGE, Instant.parse("2026-11-20T08:00:00Z")));
        TestEvents.putRaw(store, TestEvents.withdrawn("o-1", MaintenanceReason.USAGE, Instant.parse("2026-11-20T08:05:00Z")));

        job.run(NOV_20, message -> { });

        assertThat(store.read(FILE)).doesNotContain("v-1").doesNotContain("o-1").doesNotContain("vehicleId")
                .doesNotContain("orderId");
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
