package es.ulpgc.urbanmove.analytics.overview;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Sin Spring: servidores HTTP de verdad en puertos libres, para comprobar de verdad timeouts y errores. */
class OverviewServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-13T16:05:00Z"), ZoneOffset.UTC);
    private static final String FLEET = "{\"total\":2,\"byStatus\":{\"AVAILABLE\":2},\"byZone\":[]}";
    private static final String MAINTENANCE = "{\"OPEN\":2,\"WITHDRAWN\":1,\"IN_PROGRESS\":4,\"COMPLETED\":17}";
    private static final String RELOCATION = "{\"OPEN\":1,\"IN_PROGRESS\":0,\"COMPLETED\":3,\"CANCELLED\":0}";

    @Test
    void joinsTheThreeSummariesAndEverySourceIsUp() {
        try (FakeService availability = FakeService.answering(200, FLEET);
                FakeService maintenance = FakeService.answering(200, MAINTENANCE);
                FakeService relocation = FakeService.answering(200, RELOCATION)) {

            Overview overview = service(availability.port(), maintenance.port(), relocation.port(), 1500).overview();

            assertThat(overview.generatedAt()).isEqualTo(Instant.parse("2026-10-13T16:05:00Z"));
            assertThat(overview.fleet().get("total").asInt()).isEqualTo(2);
            assertThat(overview.maintenanceOrders().get("COMPLETED").asInt()).isEqualTo(17);
            assertThat(overview.relocationOrders().get("OPEN").asInt()).isEqualTo(1);
            assertThat(overview.sources()).containsExactly(Map.entry("availability", "UP"),
                    Map.entry("maintenance-orders", "UP"), Map.entry("relocation-orders", "UP"));
            assertThat(availability.paths()).containsExactly("/api/v1/availability/summary");
            assertThat(maintenance.paths()).containsExactly("/api/v1/maintenance-orders/summary");
            assertThat(relocation.paths()).containsExactly("/api/v1/relocation-orders/summary");
            assertThat(availability.authorizations().get(0)).isEqualTo("Bearer test-token");
        }
    }

    @Test
    void aServiceThatIsDownBecomesANullBlockAndTheRestIsStillReturned() {
        try (FakeService availability = FakeService.answering(200, FLEET);
                FakeService relocation = FakeService.answering(200, RELOCATION)) {

            Overview overview = service(availability.port(), FakeService.closedPort(), relocation.port(), 1500)
                    .overview();

            assertThat(overview.maintenanceOrders()).isNull();
            assertThat(overview.fleet()).isNotNull();
            assertThat(overview.relocationOrders()).isNotNull();
            assertThat(overview.sources().get("maintenance-orders")).isEqualTo("DOWN");
            assertThat(overview.sources().get("availability")).isEqualTo("UP");
        }
    }

    @Test
    void aServiceThatAnswersAnErrorOrSomethingThatIsNotJsonCountsAsDown() {
        try (FakeService broken = FakeService.answering(500, "{\"message\":\"boom\"}");
                FakeService forbidden = FakeService.answering(403, "{}");
                FakeService notJson = FakeService.answering(200, "<html>hola</html>")) {

            Overview overview = service(broken.port(), forbidden.port(), notJson.port(), 1500).overview();

            assertThat(overview.fleet()).isNull();
            assertThat(overview.maintenanceOrders()).isNull();
            assertThat(overview.relocationOrders()).isNull();
            assertThat(overview.sources().values()).containsOnly("DOWN");
        }
    }

    @Test
    void aSlowServiceIsGivenUpOnAtTheTimeoutAndDoesNotHoldTheOthersBack() {
        try (FakeService slow = FakeService.answering(200, FLEET, 3000);
                FakeService maintenance = FakeService.answering(200, MAINTENANCE);
                FakeService relocation = FakeService.answering(200, RELOCATION)) {
            OverviewService service = service(slow.port(), maintenance.port(), relocation.port(), 400);

            long start = System.nanoTime();
            Overview overview = service.overview();
            long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertThat(overview.fleet()).isNull();
            assertThat(overview.sources().get("availability")).isEqualTo("DOWN");
            assertThat(overview.maintenanceOrders()).isNotNull();
            // Una sola espera (el timeout), no la suma de los tres, y bastante menos que los 3 s del lento
            assertThat(millis).isLessThan(2000);
        }
    }

    private static OverviewService service(int availability, int maintenance, int relocation, long timeoutMillis) {
        Map<String, Integer> services = new LinkedHashMap<>();
        services.put("availability", availability);
        services.put("maintenance-orders", maintenance);
        services.put("relocation-orders", relocation);
        AnalyticsProperties properties = new AnalyticsProperties("http://127.0.0.1:PORT",
                Duration.ofMillis(timeoutMillis), services, new AnalyticsProperties.Dlq("", "us-east-1", "urbanmove-"));
        return new OverviewService(new OwnerHttp(properties, () -> "test-token"), CLOCK);
    }
}
