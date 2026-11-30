package es.ulpgc.urbanmove.lambdas.refinement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.CognitoIdentity;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import es.ulpgc.urbanmove.events.VehicleType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RefinementHandlerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-20T12:00:00Z"), ZoneOffset.UTC);

    private final InMemoryLakeStore store = new InMemoryLakeStore();

    @Test
    void aScheduledInvocationRefinesTheRecentDays() {
        TestEvents.putRaw(store, TestEvents.reserved("res-1", "centro", VehicleType.BIKE, Instant.parse("2026-11-19T10:00:00Z")));
        TestEvents.putRaw(store, TestEvents.reserved("res-2", "centro", VehicleType.BIKE, Instant.parse("2026-11-20T10:00:00Z")));
        RefinementHandler handler = new RefinementHandler(() -> store, CLOCK, 2);

        String summary = handler.handleRequest(Map.of(), new TestContext());

        assertThat(summary).contains("trusted=2").contains("filas curated=4");
        assertThat(store.keys("curated/domain=demand/")).hasSize(2);
    }

    @Test
    void aStoreFailureMakesTheInvocationFail() {
        RefinementHandler handler = new RefinementHandler(() -> {
            throw new IllegalStateException("S3 no responde");
        }, CLOCK, 2);

        assertThatThrownBy(() -> handler.handleRequest(Map.of(), new TestContext()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("S3");
    }

    @Test
    void lookbackDaysComesFromTheEnvironmentAndIsValidated() {
        assertThat(RefinementHandler.lookbackDays(null)).isEqualTo(2);
        assertThat(RefinementHandler.lookbackDays("  ")).isEqualTo(2);
        assertThat(RefinementHandler.lookbackDays("7")).isEqualTo(7);
        assertThatThrownBy(() -> RefinementHandler.lookbackDays("0")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> RefinementHandler.lookbackDays("15")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> RefinementHandler.lookbackDays("dos")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("REFINEMENT_LOOKBACK_DAYS");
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
