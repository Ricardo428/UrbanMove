package es.ulpgc.urbanmove.lambdas.detection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.CognitoIdentity;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.events.SQSBatchResponse;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.payload.RideFinished;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Comprueba que el handler traduce el lote de SQS a la lógica y devuelve solo los mensajes fallidos. */
class DetectionHandlerTest {

    private static final Instant END = Instant.parse("2026-10-13T11:00:02Z");

    private final List<String> published = new ArrayList<>();

    private final DetectionHandler handler = new DetectionHandler(new DetectionJob((type, json) -> {
        if (json.contains("v-falla")) {
            throw new IllegalStateException("SNS no responde");
        }
        published.add(type);
    }, 20));

    @Test
    void reportsOnlyTheFailedMessagesOfTheBatch() {
        SQSEvent event = new SQSEvent();
        event.setRecords(List.of(
                record("sqs-1", rideJson("v-1", 10)),
                record("sqs-2", rideJson("v-falla", 10)),
                record("sqs-3", "no es un evento"),
                record("sqs-4", rideJson("v-4", 90))));

        SQSBatchResponse response = handler.handleRequest(event, new TestContext());

        assertThat(published).containsExactly("VehicleBatteryLow");
        assertThat(response.getBatchItemFailures())
                .extracting(SQSBatchResponse.BatchItemFailure::getItemIdentifier)
                .containsExactly("sqs-2", "sqs-3");
    }

    @Test
    void anAllGoodBatchReportsNoFailures() {
        SQSEvent event = new SQSEvent();
        event.setRecords(List.of(record("sqs-1", rideJson("v-1", 10)), record("sqs-2", rideJson("v-2", 10))));

        SQSBatchResponse response = handler.handleRequest(event, new TestContext());

        assertThat(response.getBatchItemFailures()).isEmpty();
        assertThat(published).hasSize(2);
    }

    @Test
    void theThresholdComesFromTheEnvironmentWithTheSameDefaultAsAvailability() {
        assertThat(DetectionHandler.lowBatteryThreshold(null)).isEqualTo(20);
        assertThat(DetectionHandler.lowBatteryThreshold("  ")).isEqualTo(20);
        assertThat(DetectionHandler.lowBatteryThreshold("35")).isEqualTo(35);
        assertThat(DetectionHandler.lowBatteryThreshold("0")).isZero();
    }

    @Test
    void aThresholdThatIsNotAPercentageStopsTheLambdaAtStartup() {
        assertThatThrownBy(() -> DetectionHandler.lowBatteryThreshold("abc"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("LOW_BATTERY_THRESHOLD");
        assertThatThrownBy(() -> DetectionHandler.lowBatteryThreshold("150"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> DetectionHandler.lowBatteryThreshold("-1"))
                .isInstanceOf(IllegalStateException.class);
    }

    private static SQSEvent.SQSMessage record(String messageId, String body) {
        SQSEvent.SQSMessage message = new SQSEvent.SQSMessage();
        message.setMessageId(messageId);
        message.setBody(body);
        return message;
    }

    private static String rideJson(String vehicleId, int battery) {
        RideFinished ride = new RideFinished("r-1", vehicleId, "u-1", "zone-norte", "zone-sur", END, 12,
                new BigDecimal("4.50"), battery);
        return EventJson.write(new EventEnvelope(UUID.randomUUID(), END, "rides-service", "RideFinished", "v1",
                "c-test", EventJson.mapper().valueToTree(ride)));
    }

    /** Contexto mínimo: el handler solo usa el logger. */
    private static final class TestContext implements Context {

        @Override
        public String getAwsRequestId() {
            return "test";
        }

        @Override
        public String getLogGroupName() {
            return "test";
        }

        @Override
        public String getLogStreamName() {
            return "test";
        }

        @Override
        public String getFunctionName() {
            return "test";
        }

        @Override
        public String getFunctionVersion() {
            return "test";
        }

        @Override
        public String getInvokedFunctionArn() {
            return "test";
        }

        @Override
        public CognitoIdentity getIdentity() {
            return null;
        }

        @Override
        public ClientContext getClientContext() {
            return null;
        }

        @Override
        public int getRemainingTimeInMillis() {
            return 30_000;
        }

        @Override
        public int getMemoryLimitInMB() {
            return 512;
        }

        @Override
        public LambdaLogger getLogger() {
            return new LambdaLogger() {
                @Override
                public void log(String message) {
                }

                @Override
                public void log(byte[] message) {
                }
            };
        }
    }
}
