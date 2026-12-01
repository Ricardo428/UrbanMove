package es.ulpgc.urbanmove.analytics.overview;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SystemHealthServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-13T16:05:00Z"), ZoneOffset.UTC);
    private static final DeadLetterQueues NO_MESSAGES = () -> List.of(new QueueDepth("urbanmove-history-dlq", 0));

    @Test
    void aServiceIsUpOnlyIfItsHealthIsA2xxWithStatusUp() {
        try (FakeService up = FakeService.answering(200, "{\"status\":\"UP\"}");
                FakeService down = FakeService.answering(503, "{\"status\":\"DOWN\"}");
                FakeService odd = FakeService.answering(200, "{\"status\":\"OUT_OF_SERVICE\"}")) {
            Map<String, Integer> services = new LinkedHashMap<>();
            services.put("reservations", up.port());
            services.put("history", down.port());
            services.put("rides", odd.port());
            services.put("zones", FakeService.closedPort());

            SystemHealth health = service(services, NO_MESSAGES, 1500).systemHealth();

            assertThat(health.generatedAt()).isEqualTo(Instant.parse("2026-10-13T16:05:00Z"));
            assertThat(health.services()).containsExactly(new SystemHealth.ServiceStatus("reservations", "UP"),
                    new SystemHealth.ServiceStatus("history", "DOWN"), new SystemHealth.ServiceStatus("rides", "DOWN"),
                    new SystemHealth.ServiceStatus("zones", "DOWN"));
            assertThat(up.paths()).containsExactly("/actuator/health");
        }
    }

    @Test
    void failedEventsAddsUpEveryDeadLetterQueue() {
        DeadLetterQueues queues = () -> List.of(new QueueDepth("urbanmove-datalake-ingest-dlq", 2),
                new QueueDepth("urbanmove-history-dlq", 5));

        SystemHealth health = service(Map.of(), queues, 1500).systemHealth();

        assertThat(health.deadLetterQueues()).extracting(QueueDepth::queue)
                .containsExactly("urbanmove-datalake-ingest-dlq", "urbanmove-history-dlq");
        assertThat(health.failedEvents()).isEqualTo(7);
        assertThat(health.services()).isEmpty();
    }

    @Test
    void ifTheQueuesCannotBeReadTheyAreNullButTheServicesAreStillReported() {
        try (FakeService up = FakeService.answering(200, "{\"status\":\"UP\"}")) {
            DeadLetterQueues unreachable = () -> {
                throw new DeadLetterQueues.DeadLetterQueuesUnavailableException(new RuntimeException("sin red"));
            };

            SystemHealth health = service(Map.of("reservations", up.port()), unreachable, 1500).systemHealth();

            assertThat(health.deadLetterQueues()).isNull();
            assertThat(health.failedEvents()).isNull();
            assertThat(health.services()).containsExactly(new SystemHealth.ServiceStatus("reservations", "UP"));
        }
    }

    @Test
    void ifReadingTheQueuesHangsItIsGivenUpOnAtTheTimeout() {
        DeadLetterQueues hanging = () -> {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return List.of();
        };

        long start = System.nanoTime();
        SystemHealth health = service(Map.of(), hanging, 300).systemHealth();
        long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

        assertThat(health.deadLetterQueues()).isNull();
        assertThat(health.failedEvents()).isNull();
        assertThat(millis).isLessThan(2500);
    }

    @Test
    void anUnexpectedErrorWhileReadingTheQueuesAlsoGivesNull() {
        DeadLetterQueues broken = () -> {
            throw new IllegalStateException("fallo inesperado");
        };

        SystemHealth health = service(Map.of(), broken, 1500).systemHealth();

        assertThat(health.deadLetterQueues()).isNull();
    }

    private static SystemHealthService service(Map<String, Integer> services, DeadLetterQueues queues,
            long timeoutMillis) {
        AnalyticsProperties properties = new AnalyticsProperties("http://127.0.0.1:PORT",
                Duration.ofMillis(timeoutMillis), services, new AnalyticsProperties.Dlq("", "us-east-1", "urbanmove-"));
        return new SystemHealthService(new OwnerHttp(properties, () -> "test-token"), properties, queues, CLOCK);
    }
}
