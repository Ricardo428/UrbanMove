package es.ulpgc.urbanmove.lambdas.detection;

import static org.assertj.core.api.Assertions.assertThat;

import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.MaintenanceReason;
import es.ulpgc.urbanmove.events.payload.RideFinished;
import es.ulpgc.urbanmove.events.payload.UserDeactivated;
import es.ulpgc.urbanmove.events.payload.VehicleBatteryLow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La regla de detección y su idempotencia, con un destino en memoria en vez de SNS. */
class DetectionJobTest {

    private static final int THRESHOLD = 20;
    private static final Instant END = Instant.parse("2026-10-13T11:00:02Z");

    private final List<String> publishedTypes = new ArrayList<>();
    private final List<String> publishedJson = new ArrayList<>();
    private final DetectionJob job = new DetectionJob(this::record, THRESHOLD);

    private void record(String type, String json) {
        if (json.contains("v-falla")) {
            throw new IllegalStateException("SNS no responde");
        }
        publishedTypes.add(type);
        publishedJson.add(json);
    }

    @Test
    void aRideBelowTheThresholdPublishesVehicleBatteryLowWithTheDataOfTheRide() {
        UUID rideEventId = UUID.randomUUID();
        DetectionJob.Result result = run(message("sqs-1", rideEventId, "v-0042", 14, "c-9e3340b7"));

        assertThat(result.published()).isEqualTo(1);
        assertThat(result.failedIds()).isEmpty();
        assertThat(publishedTypes).containsExactly("VehicleBatteryLow");
        EventEnvelope event = EventJson.read(publishedJson.get(0));
        assertThat(event.type()).isEqualTo("VehicleBatteryLow");
        assertThat(event.version()).isEqualTo("v1");
        assertThat(event.source()).isEqualTo("lambda-maintenance-detection");
        assertThat(event.correlationId()).isEqualTo("c-9e3340b7");
        assertThat(event.timestamp()).isEqualTo(END);
        assertThat(event.eventId()).isEqualTo(DetectionJob.detectionId(rideEventId));
        assertThat(event.payloadAs(VehicleBatteryLow.class))
                .isEqualTo(new VehicleBatteryLow("v-0042", MaintenanceReason.BATTERY_LOW, 14, END));
    }

    @Test
    void theThresholdIsStrictLikeInAvailability() {
        DetectionJob.Result result = run(
                message("sqs-1", UUID.randomUUID(), "v-1", THRESHOLD - 1, "c-1"),
                message("sqs-2", UUID.randomUUID(), "v-2", THRESHOLD, "c-2"),
                message("sqs-3", UUID.randomUUID(), "v-3", 100, "c-3"));

        assertThat(result.published()).isEqualTo(1);
        assertThat(result.skipped()).isEqualTo(2);
        assertThat(publishedJson).hasSize(1).first().asString().contains("v-1");
    }

    @Test
    void processingTheSameRideTwiceProducesTheExactSameEvent() {
        UUID rideEventId = UUID.randomUUID();
        String message = rideJson(rideEventId, "v-0042", 14, "c-1");

        job.run(List.of(new DetectionJob.Message("sqs-1", message)), log -> { });
        job.run(List.of(new DetectionJob.Message("sqs-1", message)), log -> { });

        assertThat(publishedJson).hasSize(2);
        assertThat(publishedJson.get(1)).isEqualTo(publishedJson.get(0));
    }

    @Test
    void differentRidesProduceDifferentEventIds() {
        run(message("sqs-1", UUID.randomUUID(), "v-0042", 14, "c-1"),
                message("sqs-2", UUID.randomUUID(), "v-0042", 14, "c-1"));

        assertThat(EventJson.read(publishedJson.get(0)).eventId())
                .isNotEqualTo(EventJson.read(publishedJson.get(1)).eventId());
    }

    @Test
    void aMessageThatIsNotARideFinishedIsLeftAloneAndCountsAsHandled() {
        Instant now = Instant.parse("2026-11-14T10:00:00Z");
        String other = EventJson.write(new EventEnvelope(UUID.randomUUID(), now, "profiles", "UserDeactivated", "v1",
                "c-x", EventJson.mapper().valueToTree(new UserDeactivated("u-1001", now))));

        DetectionJob.Result result = job.run(List.of(new DetectionJob.Message("sqs-1", other)), log -> { });

        assertThat(result.published()).isZero();
        assertThat(result.skipped()).isEqualTo(1);
        assertThat(result.failedIds()).isEmpty();
        assertThat(publishedJson).isEmpty();
    }

    @Test
    void aBadMessageOrAFailingPublishFailsOnlyThatMessage() {
        DetectionJob.Result result = job.run(List.of(
                        new DetectionJob.Message("sqs-1", rideJson(UUID.randomUUID(), "v-1", 10, "c-1")),
                        new DetectionJob.Message("sqs-2", rideJson(UUID.randomUUID(), "v-falla", 10, "c-2")),
                        new DetectionJob.Message("sqs-3", "no es un evento"),
                        new DetectionJob.Message("sqs-4", rideJson(UUID.randomUUID(), "v-4", 10, "c-4"))),
                log -> { });

        assertThat(result.published()).isEqualTo(2);
        assertThat(result.failedIds()).containsExactly("sqs-2", "sqs-3");
    }

    @Test
    void aRideFinishedWithoutBatteryLevelFailsInsteadOfBeingReadAsZeroPercent() {
        String broken = EventJson.write(new EventEnvelope(UUID.randomUUID(), END, "rides-service", "RideFinished",
                "v1", "c-1", EventJson.mapper().createObjectNode().put("vehicleId", "v-1").put("endTime",
                        END.toString())));

        DetectionJob.Result result = job.run(List.of(new DetectionJob.Message("sqs-1", broken)), log -> { });

        assertThat(publishedJson).isEmpty();
        assertThat(result.failedIds()).containsExactly("sqs-1");
    }

    private DetectionJob.Result run(DetectionJob.Message... messages) {
        return job.run(List.of(messages), log -> { });
    }

    private static DetectionJob.Message message(String id, UUID rideEventId, String vehicleId, int battery,
            String correlationId) {
        return new DetectionJob.Message(id, rideJson(rideEventId, vehicleId, battery, correlationId));
    }

    private static String rideJson(UUID eventId, String vehicleId, int battery, String correlationId) {
        RideFinished ride = new RideFinished("r-1", vehicleId, "u-1", "zone-norte", "zone-sur", END, 12,
                new BigDecimal("4.50"), battery);
        return EventJson.write(new EventEnvelope(eventId, END, "rides-service", "RideFinished", "v1", correlationId,
                EventJson.mapper().valueToTree(ride)));
    }
}
