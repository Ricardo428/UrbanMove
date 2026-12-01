package es.ulpgc.urbanmove.analytics.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import es.ulpgc.urbanmove.analytics.AbstractIntegrationTest;
import es.ulpgc.urbanmove.common.security.JwtTokenService;
import es.ulpgc.urbanmove.common.security.Role;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * GET /overview y /system-health (docs/apis/api-analytics.md, secciones 7 y 8) con servicios de mentira en puertos
 * libres y la lectura de colas sustituida. La lógica fina (timeouts, degradación) se prueba sin Spring en
 * OverviewServiceTest y SystemHealthServiceTest; aquí solo la seguridad y la forma del JSON.
 */
@SuppressWarnings({"rawtypes", "unchecked"})
class OverviewApiTest extends AbstractIntegrationTest {

    private static final FakeService AVAILABILITY = FakeService.answering(200,
            "{\"total\":1,\"byStatus\":{\"AVAILABLE\":1},\"byZone\":[{\"zoneId\":\"zone-centro\",\"AVAILABLE\":1}]}");
    private static final FakeService MAINTENANCE = FakeService.answering(200,
            "{\"OPEN\":2,\"WITHDRAWN\":1,\"IN_PROGRESS\":4,\"COMPLETED\":17}");
    private static final FakeService RELOCATION = FakeService.answering(500, "{\"message\":\"caído\"}");
    private static final FakeService RESERVATIONS = FakeService.answering(200, "{\"status\":\"UP\"}");

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        registry.add("urbanmove.analytics.url-template", () -> "http://127.0.0.1:PORT");
        registry.add("urbanmove.analytics.services.availability", AVAILABILITY::port);
        registry.add("urbanmove.analytics.services.maintenance-orders", MAINTENANCE::port);
        registry.add("urbanmove.analytics.services.relocation-orders", RELOCATION::port);
        registry.add("urbanmove.analytics.services.reservations", RESERVATIONS::port);
    }

    @AfterAll
    static void stopFakes() {
        AVAILABILITY.close();
        MAINTENANCE.close();
        RELOCATION.close();
        RESERVATIONS.close();
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JwtTokenService tokens;

    @MockBean
    private DeadLetterQueues deadLetterQueues;

    @Test
    void theOverviewJoinsTheOwnersAndMarksTheOneThatFailedAsDown() {
        ResponseEntity<Map> response = get("/overview", Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map body = response.getBody();
        assertThat(body.get("generatedAt")).isNotNull();
        assertThat(((Map) body.get("fleet")).get("total")).isEqualTo(1);
        assertThat(((Map) body.get("maintenanceOrders")).get("COMPLETED")).isEqualTo(17);
        assertThat(body).containsEntry("relocationOrders", null);
        assertThat((Map<String, Object>) body.get("sources")).containsEntry("availability", "UP")
                .containsEntry("maintenance-orders", "UP").containsEntry("relocation-orders", "DOWN");
    }

    @Test
    void theOverviewCallsTheOwnersWithAServiceTokenOfAnAdmin() {
        get("/overview", Role.ADMIN);

        String header = AVAILABILITY.authorizations().get(AVAILABILITY.authorizations().size() - 1);
        assertThat(header).startsWith("Bearer ");
    }

    @Test
    void theSystemHealthReportsServicesAndQueues() {
        when(deadLetterQueues.depths()).thenReturn(List.of(new QueueDepth("urbanmove-history-dlq", 3)));

        ResponseEntity<Map> response = get("/system-health", Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map body = response.getBody();
        List<Map> services = (List<Map>) body.get("services");
        assertThat(services).filteredOn(service -> "reservations".equals(service.get("name")))
                .extracting(service -> service.get("status")).containsExactly("UP");
        // Los servicios cuyo puerto no escucha nadie, o que no hablan como un servicio, salen DOWN
        assertThat(services).filteredOn(service -> "availability".equals(service.get("name")))
                .extracting(service -> service.get("status")).containsExactly("DOWN");
        assertThat((List<Map>) body.get("deadLetterQueues")).containsExactly(
                Map.of("queue", "urbanmove-history-dlq", "messages", 3));
        assertThat(body.get("failedEvents")).isEqualTo(3);
    }

    @Test
    void ifTheQueuesCannotBeReadTheyComeAsNull() {
        when(deadLetterQueues.depths())
                .thenThrow(new DeadLetterQueues.DeadLetterQueuesUnavailableException(new RuntimeException("sin red")));

        Map body = get("/system-health", Role.ADMIN).getBody();

        assertThat(body).containsEntry("deadLetterQueues", null).containsEntry("failedEvents", null);
        assertThat((List) body.get("services")).isNotEmpty();
    }

    @Test
    void onlyAnAdminCanSeeThem() {
        for (String path : List.of("/overview", "/system-health")) {
            assertThat(get(path, Role.USER).getStatusCode()).as(path).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(get(path, Role.MAINTENANCE).getStatusCode()).as(path).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(rest.getForEntity("/api/v1/analytics" + path, Map.class).getStatusCode()).as(path)
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    private ResponseEntity<Map> get(String path, Role role) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(tokens.generate("dashboard-1", role));
        return rest.exchange("/api/v1/analytics" + path, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    }
}
