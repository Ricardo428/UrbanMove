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

class ReservationsDomainTest {

    private static final DayRange NOV_20 = new DayRange(LocalDate.parse("2026-11-20"), LocalDate.parse("2026-11-20"));
    private static final String FILE = "curated/domain=reservations/event_date=2026-11-20/reservations.jsonl";

    private final InMemoryLakeStore store = new InMemoryLakeStore();
    private final RefinementJob job = new RefinementJob(store, RefinementJob.defaultDomains(),
            Clock.fixed(Instant.parse("2026-11-20T12:00:00Z"), ZoneOffset.UTC));

    @Test
    void aReservationWithoutAnyOutcomeIsPending() {
        reserve("res-1", "2026-11-20T09:00:00Z");

        job.run(NOV_20, message -> { });

        assertThat(rows().get(0).toString()).isEqualTo("{\"reservationId\":\"res-1\",\"zoneId\":\"centro\","
                + "\"vehicleType\":\"BIKE\",\"createdAt\":\"2026-11-20T09:00:00Z\",\"outcome\":\"PENDING\"}");
    }

    @Test
    void eachWayOfEndingGivesItsOutcome() {
        reserve("res-1", "2026-11-20T09:00:00Z");
        reserve("res-2", "2026-11-20T09:01:00Z");
        reserve("res-3", "2026-11-20T09:02:00Z");
        TestEvents.putRaw(store, TestEvents.started("ride-1", "res-1", "centro", VehicleType.BIKE,
                Instant.parse("2026-11-20T09:05:00Z")));
        TestEvents.putRaw(store, TestEvents.cancelled("res-2", Instant.parse("2026-11-20T09:06:00Z")));
        TestEvents.putRaw(store, TestEvents.expired("res-3", Instant.parse("2026-11-20T09:12:00Z")));

        job.run(NOV_20, message -> { });

        List<JsonNode> rows = rows();
        assertThat(rows.get(0).get("outcome").asText()).isEqualTo("USED");
        assertThat(rows.get(0).get("resolvedAt").asText()).isEqualTo("2026-11-20T09:05:00Z");
        assertThat(rows.get(1).get("outcome").asText()).isEqualTo("CANCELLED");
        assertThat(rows.get(2).get("outcome").asText()).isEqualTo("EXPIRED");
    }

    @Test
    void anOutcomeThatArrivesLaterTurnsTheFactFromPendingToResolvedOnTheNextRun() {
        reserve("res-1", "2026-11-20T09:00:00Z");
        job.run(NOV_20, message -> { });
        assertThat(rows().get(0).get("outcome").asText()).isEqualTo("PENDING");

        TestEvents.putRaw(store, TestEvents.expired("res-1", Instant.parse("2026-11-20T09:10:00Z")));
        job.run(NOV_20, message -> { });

        assertThat(rows().get(0).get("outcome").asText()).isEqualTo("EXPIRED");
    }

    @Test
    void theDayOfTheFactIsTheDayOfCreationEvenIfItEndsTheNextDay() {
        reserve("res-1", "2026-11-19T23:58:00Z");
        TestEvents.putRaw(store, TestEvents.expired("res-1", Instant.parse("2026-11-20T00:08:00Z")));

        job.run(new DayRange(LocalDate.parse("2026-11-19"), LocalDate.parse("2026-11-20")), message -> { });

        assertThat(store.keys("curated/domain=reservations/")).containsExactly(
                "curated/domain=reservations/event_date=2026-11-19/reservations.jsonl");
        assertThat(store.read("curated/domain=reservations/event_date=2026-11-19/reservations.jsonl"))
                .contains("\"outcome\":\"EXPIRED\"");
    }

    @Test
    void ifTwoOutcomesExistTheFirstOneCounts() {
        reserve("res-1", "2026-11-20T09:00:00Z");
        TestEvents.putRaw(store, TestEvents.expired("res-1", Instant.parse("2026-11-20T09:10:00Z")));
        TestEvents.putRaw(store, TestEvents.cancelled("res-1", Instant.parse("2026-11-20T09:05:00Z")));

        job.run(NOV_20, message -> { });

        assertThat(rows().get(0).get("outcome").asText()).isEqualTo("CANCELLED");
    }

    @Test
    void anOutcomeWithoutItsReservationAndUsersAreNotInTheFacts() {
        TestEvents.putRaw(store, TestEvents.cancelled("huerfana", Instant.parse("2026-11-20T09:06:00Z")));
        reserve("res-1", "2026-11-20T09:00:00Z");

        job.run(NOV_20, message -> { });

        assertThat(rows()).hasSize(1);
        assertThat(store.read(FILE)).doesNotContain("userId").doesNotContain("u-1").doesNotContain("huerfana");
    }

    @Test
    void theSameReservationPublishedTwiceCountsOnce() {
        reserve("res-1", "2026-11-20T09:00:00Z");
        reserve("res-1", "2026-11-20T09:00:30Z");

        job.run(NOV_20, message -> { });

        assertThat(rows()).hasSize(1);
    }

    private void reserve(String reservationId, String at) {
        TestEvents.putRaw(store, TestEvents.reserved(reservationId, "centro", VehicleType.BIKE, Instant.parse(at)));
    }

    private List<JsonNode> rows() {
        List<JsonNode> rows = new ArrayList<>();
        for (String line : store.read(FILE).split("\n")) {
            try {
                rows.add(EventJson.mapper().readTree(line));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return rows;
    }
}
