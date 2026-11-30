package es.ulpgc.urbanmove.lambdas.refinement;

import static org.assertj.core.api.Assertions.assertThat;

import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.VehicleType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TrustedStageTest {

    private static final LocalDate DAY = LocalDate.parse("2026-11-20");
    private static final String RESERVED_FILE =
            "trusted/event_type=VehicleReserved/event_date=2026-11-20/events.jsonl";
    private static final String QUARANTINE_FILE = "quarantine/event_date=2026-11-20/rejected.jsonl";

    private final InMemoryLakeStore store = new InMemoryLakeStore();
    private final List<String> log = new ArrayList<>();

    @Test
    void writesOneSortedFilePerTypeAndDay() {
        EventEnvelope later = TestEvents.reserved("r-2", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T11:00:00Z"));
        EventEnvelope earlier = TestEvents.reserved("r-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:00:00Z"));
        TestEvents.putRaw(store, later);
        TestEvents.putRaw(store, earlier);
        TestEvents.putRaw(store, TestEvents.started("ride-1", null, "norte", VehicleType.SCOOTER,
                Instant.parse("2026-11-20T09:30:00Z")));

        TrustedStage.Result result = new TrustedStage(store).run(List.of(DAY), log::add);

        assertThat(result.accepted()).isEqualTo(3);
        assertThat(store.keys("trusted/")).hasSize(2);
        assertThat(lines(RESERVED_FILE)).containsExactly(EventJson.write(earlier), EventJson.write(later));
    }

    @Test
    void theSameEventTwiceInRawCountsOnce() {
        EventEnvelope event = TestEvents.reserved("r-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:00:00Z"));
        TestEvents.putRaw(store, event);
        // Otra copia con la misma identidad, escrita en otra clave (otro source).
        store.write("raw/event_date=2026-11-20/event_type=VehicleReserved/source=otro/" + event.eventId() + ".json",
                EventJson.write(event));

        TrustedStage.Result result = new TrustedStage(store).run(List.of(DAY), log::add);

        assertThat(result.accepted()).isEqualTo(1);
        assertThat(result.duplicates()).isEqualTo(1);
        assertThat(lines(RESERVED_FILE)).hasSize(1);
    }

    @Test
    void invalidEventsGoToQuarantineWithTheirReasonAndNotToTrusted() {
        EventEnvelope good = TestEvents.reserved("r-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:00:00Z"));
        TestEvents.putRaw(store, good);
        String badKey = TestEvents.putRaw(store,
                TestEvents.reserved("r-2", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:05:00Z")),
                "esto no es un evento");

        TrustedStage.Result result = new TrustedStage(store).run(List.of(DAY), log::add);

        assertThat(result.rejected()).isEqualTo(1);
        assertThat(lines(RESERVED_FILE)).hasSize(1);
        assertThat(lines(QUARANTINE_FILE)).hasSize(1);
        assertThat(lines(QUARANTINE_FILE).get(0)).contains(badKey).contains("reason");
    }

    @Test
    void runningTwiceLeavesTheSameLake() {
        TestEvents.putRaw(store, TestEvents.reserved("r-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:00:00Z")));
        TestEvents.putRaw(store, TestEvents.reserved("r-2", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:05:00Z")),
                "roto");
        new TrustedStage(store).run(List.of(DAY), log::add);
        var firstRun = new java.util.TreeMap<>(store.objects);

        new TrustedStage(store).run(List.of(DAY), log::add);

        assertThat(store.objects).isEqualTo(firstRun);
    }

    @Test
    void aLateEventEntersTheNextRunAndAFixedRawFileClearsTheQuarantine() {
        TestEvents.putRaw(store, TestEvents.reserved("r-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:00:00Z")));
        EventEnvelope broken = TestEvents.reserved("r-2", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:05:00Z"));
        String key = TestEvents.putRaw(store, broken, "roto");
        new TrustedStage(store).run(List.of(DAY), log::add);
        assertThat(store.keys("quarantine/")).hasSize(1);

        store.write(key, EventJson.write(broken));
        TestEvents.putRaw(store, TestEvents.reserved("r-3", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T09:10:00Z")));
        new TrustedStage(store).run(List.of(DAY), log::add);

        assertThat(lines(RESERVED_FILE)).hasSize(3);
        assertThat(store.keys("quarantine/")).isEmpty();
    }

    @Test
    void aDayWithoutEventsWritesNothing() {
        new TrustedStage(store).run(List.of(DAY), log::add);

        assertThat(store.objects).isEmpty();
    }

    private List<String> lines(String key) {
        return List.of(store.read(key).split("\n"));
    }
}
