package es.ulpgc.urbanmove.lambdas.refinement;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.VehicleType;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class EventValidatorTest {

    private static final Instant AT = Instant.parse("2026-11-20T10:00:00Z");
    private static final LocalDate DAY = LocalDate.parse("2026-11-20");

    @Test
    void aWellFormedEventIsAccepted() {
        EventEnvelope event = TestEvents.reserved("r-1", "centro", VehicleType.BIKE, AT);

        EventValidator.Verdict verdict = EventValidator.validate(EventJson.write(event), DAY);

        assertThat(verdict.accepted()).isTrue();
        assertThat(verdict.event()).isEqualTo(event);
    }

    @Test
    void fieldsTheContractAllowsToBeNullDoNotInvalidateTheEvent() {
        EventEnvelope event = TestEvents.started("ride-1", null, "centro", null, AT);

        assertThat(EventValidator.validate(EventJson.write(event), DAY).accepted()).isTrue();
    }

    @Test
    void textThatIsNotAnEnvelopeIsRejected() {
        assertThat(EventValidator.validate("no es json", DAY).rejection()).contains("sobre");
        assertThat(EventValidator.validate("{\"foo\":1}", DAY).accepted()).isFalse();
    }

    @Test
    void anUnknownTypeIsRejected() {
        ObjectNode json = asNode(TestEvents.reserved("r-1", "centro", VehicleType.BIKE, AT));
        json.put("type", "PlatoVolador");

        assertThat(EventValidator.validate(json.toString(), DAY).rejection()).contains("desconocido");
    }

    @Test
    void anUnsupportedVersionIsRejected() {
        ObjectNode json = asNode(TestEvents.reserved("r-1", "centro", VehicleType.BIKE, AT));
        json.put("version", "v9");

        assertThat(EventValidator.validate(json.toString(), DAY).rejection()).contains("versión");
    }

    @Test
    void aMissingRequiredPayloadFieldIsRejected() {
        ObjectNode json = asNode(TestEvents.reserved("r-1", "centro", VehicleType.BIKE, AT));
        ((ObjectNode) json.get("payload")).remove("zoneId");

        assertThat(EventValidator.validate(json.toString(), DAY).rejection()).contains("zoneId");
    }

    @Test
    void aPayloadThatDoesNotFitItsClassIsRejected() {
        ObjectNode json = asNode(TestEvents.reserved("r-1", "centro", VehicleType.BIKE, AT));
        ((ObjectNode) json.get("payload")).put("expiresAt", "mañana");

        assertThat(EventValidator.validate(json.toString(), DAY).accepted()).isFalse();
    }

    @Test
    void anEventInThePartitionOfAnotherDayIsRejected() {
        EventEnvelope event = TestEvents.reserved("r-1", "centro", VehicleType.BIKE, AT);

        EventValidator.Verdict verdict = EventValidator.validate(EventJson.write(event), DAY.plusDays(1));

        assertThat(verdict.rejection()).contains("partición");
    }

    private static ObjectNode asNode(EventEnvelope event) {
        try {
            return (ObjectNode) EventJson.mapper().readTree(EventJson.write(event));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
