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

class RefinementJobTest {

    private static final DayRange NOV_20 = new DayRange(LocalDate.parse("2026-11-20"), LocalDate.parse("2026-11-20"));
    private static final String REQUESTS = "curated/domain=demand/event_date=2026-11-20/requests.jsonl";

    private final InMemoryLakeStore store = new InMemoryLakeStore();
    private final List<String> log = new ArrayList<>();
    private static final Instant NOW = Instant.parse("2026-11-20T12:34:56Z");
    private static final String WATERMARK = "curated/_meta/refinement.json";

    private final RefinementJob job = new RefinementJob(store, RefinementJob.defaultDomains(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void demandFactsComeFromReservationsAndRidesWithoutReservation() {
        TestEvents.putRaw(store, TestEvents.reserved("res-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:00:00Z")));
        // Este viaje viene de res-1: no cuenta otra vez.
        TestEvents.putRaw(store, TestEvents.started("ride-1", "res-1", "centro", VehicleType.BIKE,
                Instant.parse("2026-11-20T09:03:00Z")));
        // Este viaje empezó sin reserva y es una petición por sí mismo.
        TestEvents.putRaw(store, TestEvents.started("ride-2", null, "norte", VehicleType.SCOOTER,
                Instant.parse("2026-11-20T09:10:00Z")));

        RefinementJob.Result result = job.run(NOV_20, log::add);

        // Dos peticiones de demanda y la fila de reserva res-1 en el dominio de reservas.
        assertThat(result.curatedRows()).isEqualTo(3);
        List<JsonNode> rows = rows(REQUESTS);
        assertThat(rows.get(0).get("requestId").asText()).isEqualTo("res-1");
        assertThat(rows.get(0).get("kind").asText()).isEqualTo("RESERVATION");
        assertThat(rows.get(0).get("zoneId").asText()).isEqualTo("centro");
        assertThat(rows.get(0).get("vehicleType").asText()).isEqualTo("BIKE");
        assertThat(rows.get(0).get("at").asText()).isEqualTo("2026-11-20T09:00:00Z");
        assertThat(rows.get(1).get("requestId").asText()).isEqualTo("ride-2");
        assertThat(rows.get(1).get("kind").asText()).isEqualTo("RIDE");
        assertThat(rows.get(1).get("vehicleType").asText()).isEqualTo("SCOOTER");
    }

    @Test
    void eventsWithoutVehicleTypeAreMarkedUnknown() {
        TestEvents.putRaw(store, TestEvents.reserved("res-1", "centro", null, Instant.parse("2026-11-20T09:00:00Z")));

        job.run(NOV_20, log::add);

        assertThat(rows(REQUESTS).get(0).get("vehicleType").asText()).isEqualTo("UNKNOWN");
    }

    @Test
    void curatedFactsDoNotCarryTheUser() {
        TestEvents.putRaw(store, TestEvents.reserved("res-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:00:00Z")));

        job.run(NOV_20, log::add);

        assertThat(store.read(REQUESTS)).doesNotContain("userId").doesNotContain("u-1");
    }

    @Test
    void runningTwiceLeavesTheSameLake() {
        TestEvents.putRaw(store, TestEvents.reserved("res-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:00:00Z")));
        TestEvents.putRaw(store, TestEvents.started("ride-2", null, "norte", VehicleType.SCOOTER,
                Instant.parse("2026-11-20T09:10:00Z")));
        job.run(NOV_20, log::add);
        var firstRun = new java.util.TreeMap<>(store.objects);

        job.run(NOV_20, log::add);

        assertThat(store.objects).isEqualTo(firstRun);
    }

    @Test
    void onlyTheDaysOfTheWindowAreWrittenToCurated() {
        TestEvents.putRaw(store, TestEvents.reserved("res-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-19T23:50:00Z")));
        TestEvents.putRaw(store, TestEvents.reserved("res-2", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T00:10:00Z")));

        job.run(NOV_20, log::add);

        assertThat(store.keys("curated/domain=demand/")).containsExactly(REQUESTS);
        // El día anterior se refina como contexto (para unir eventos que cruzan la medianoche), pero no entra en curated.
        assertThat(store.keys("trusted/")).hasSize(2);
        assertThat(rows(REQUESTS)).hasSize(1);
    }

    @Test
    void aWindowOfSeveralDaysWritesAFilePerDayAndAnEmptyLakeWritesNothing() {
        job.run(NOV_20, log::add);
        assertThat(store.keys("curated/domain=")).isEmpty();
        assertThat(store.keys("trusted/")).isEmpty();

        TestEvents.putRaw(store, TestEvents.reserved("res-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-19T23:50:00Z")));
        TestEvents.putRaw(store, TestEvents.reserved("res-2", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T00:10:00Z")));
        job.run(new DayRange(LocalDate.parse("2026-11-19"), LocalDate.parse("2026-11-20")), log::add);

        assertThat(store.keys("curated/domain=demand/")).hasSize(2);
    }

    @Test
    void leavesAWatermarkWithTheInstantTheRunStartedReading() {
        job.run(NOV_20, log::add);

        assertThat(store.read(WATERMARK)).contains("\"refinedUpTo\":\"2026-11-20T12:34:56Z\"")
                .contains("\"toDate\":\"2026-11-20\"");
    }

    @Test
    void theWatermarkAdvancesOnEveryRunEvenWithoutNewEvents() {
        job.run(NOV_20, log::add);
        InMemoryLakeStore other = new InMemoryLakeStore();
        new RefinementJob(other, RefinementJob.defaultDomains(),
                Clock.fixed(NOW.plusSeconds(60), ZoneOffset.UTC)).run(NOV_20, log::add);

        assertThat(other.read(WATERMARK)).contains("2026-11-20T12:35:56Z");
    }

    @Test
    void recalculatingAPastPeriodDoesNotMoveTheWatermark() {
        job.run(new DayRange(LocalDate.parse("2026-11-10"), LocalDate.parse("2026-11-12")), log::add);

        assertThat(store.keys("curated/_meta/")).isEmpty();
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
