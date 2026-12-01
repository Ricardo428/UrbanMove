package es.ulpgc.urbanmove.analytics.operations;

import static org.assertj.core.api.Assertions.assertThat;

import es.ulpgc.urbanmove.analytics.AbstractIntegrationTest;
import es.ulpgc.urbanmove.common.security.JwtTokenService;
import es.ulpgc.urbanmove.common.security.Role;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** Contrato en docs/apis/api-analytics.md, sección 6 (operaciones) y 10 (escritura de la ventana de operations). */
@SuppressWarnings({"rawtypes", "unchecked"})
class OperationsApiTest extends AbstractIntegrationTest {

    private static final String BASE = "/api/v1/analytics";
    private static final Instant FROM = Instant.parse("2026-10-12T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-15T00:00:00Z");
    private static final Instant UP_TO = Instant.parse("2026-10-13T15:59:40Z");
    private static final String QUERY = "?from=2026-10-12T00:00:00Z&to=2026-10-15T00:00:00Z";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenService tokens;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM mart_operations");
        jdbc.update("DELETE FROM mart_refresh");
    }

    @Test
    void theEndpointNeedsAnAdminToken() {
        assertThat(rest.getForEntity(BASE + "/operations", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        for (Role role : List.of(Role.USER, Role.MAINTENANCE)) {
            assertThat(get("/operations", role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(put(window(FROM, TO), role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    @Test
    void writingAWindowReplacesTheDaysInsideAndKeepsTheOnesOutside() {
        put(window(FROM, TO, row("2026-10-12", "centro", "BIKE", 3, 1, 1, 1, 60),
                row("2026-10-13", "centro", "BIKE", 2, 2, 0, 0, 0)), Role.ADMIN);

        ResponseEntity<Map> second = put(window(Instant.parse("2026-10-13T00:00:00Z"), TO,
                row("2026-10-13", "norte", "SCOOTER", 1, 3, 0, 0, 0)), Role.ADMIN);

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).containsEntry("mart", "operations").containsEntry("rowsWritten", 1);
        List<Map> rows = rows("/operations" + QUERY);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("day", "2026-10-12").containsEntry("zoneId", "centro");
        assertThat(rows.get(1)).containsEntry("day", "2026-10-13").containsEntry("zoneId", "norte");
    }

    @Test
    void repeatingTheSameRequestLeavesTheSameResultAndAnEmptyWindowClearsTheDays() {
        Map body = window(FROM, TO, row("2026-10-13", "centro", "BIKE", 2, 2, 0, 0, 0));

        put(body, Role.ADMIN);
        put(body, Role.ADMIN);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mart_operations", Integer.class)).isEqualTo(1);

        assertThat(put(window(FROM, TO), Role.ADMIN).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rows("/operations" + QUERY)).isEmpty();
    }

    @Test
    void anInvalidRequestIsA400AndLeavesThePreviousWindowAsItWas() {
        put(window(FROM, TO, row("2026-10-13", "centro", "BIKE", 2, 2, 0, 0, 0)), Role.ADMIN);

        ResponseEntity<Map> notWholeDays = put(window(Instant.parse("2026-10-12T10:00:00Z"), TO,
                row("2026-10-13", "centro", "BIKE", 9, 0, 0, 0, 0)), Role.ADMIN);
        ResponseEntity<Map> tooManyTimed = put(window(FROM, TO, row("2026-10-13", "centro", "BIKE", 1, 1, 1, 2, 10)),
                Role.ADMIN);
        ResponseEntity<Map> badType = put(window(FROM, TO, row("2026-10-13", "centro", "CAR", 1, 0, 0, 0, 0)),
                Role.ADMIN);
        ResponseEntity<Map> badDay = put(Map.of("windowFrom", FROM.toString(), "windowTo", TO.toString(), "dataUpTo",
                UP_TO.toString(), "rows", List.of(Map.of("day", "ayer"))), Role.ADMIN);

        assertThat(notWholeDays.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(tooManyTimed.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badType.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badDay.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(rows("/operations" + QUERY)).hasSize(1);
        assertThat(rows("/operations" + QUERY).get(0)).containsEntry("hotspots", 2);
    }

    @Test
    void theResponseDerivesTheAverageDelayOrNullWhenNoCompletedOrderHasAKnownCreation() {
        put(window(FROM, TO, row("2026-10-13", "centro", "SCOOTER", 3, 1, 1, 1, 90),
                row("2026-10-13", "norte", "BIKE", 1, 2, 0, 0, 0), row("2026-10-13", "sur", "UNKNOWN", 0, 0, 2, 0, 0)),
                Role.ADMIN);

        ResponseEntity<Map> response = get("/operations" + QUERY, Role.ADMIN);

        assertThat(response.getBody()).containsEntry("granularity", "day").containsEntry("dataUpTo", "2026-10-13T15:59:40Z");
        assertThat(response.getBody().get("dataAsOf")).isNotNull();
        List<Map> rows = (List<Map>) response.getBody().get("rows");
        assertThat(rows).hasSize(3);
        // Orden por día, zona y tipo: centro, norte, sur
        assertThat(rows.get(0)).containsEntry("hotspots", 3).containsEntry("ordersCreated", 1)
                .containsEntry("ordersCompleted", 1);
        assertThat(new BigDecimal(rows.get(0).get("avgDelayMinutes").toString())).isEqualByComparingTo("90");
        assertThat(rows.get(1)).containsEntry("avgDelayMinutes", null);
        assertThat(rows.get(2)).containsEntry("avgDelayMinutes", null);
    }

    @Test
    void withoutAnyBuildTheListIsEmptyAndTheDataIsMarkedAsNeverBuilt() {
        ResponseEntity<Map> response = get("/operations" + QUERY, Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("dataAsOf", null).containsEntry("dataUpTo", null);
        assertThat((List) response.getBody().get("rows")).isEmpty();
    }

    @Test
    void filtersAndTheIntervalWorkOnTheStartOfTheDay() {
        put(window(FROM, TO, row("2026-10-12", "centro", "BIKE", 1, 1, 1, 1, 60),
                row("2026-10-13", "centro", "SCOOTER", 2, 0, 0, 0, 0), row("2026-10-13", "norte", "BIKE", 3, 0, 0, 0, 0)),
                Role.ADMIN);

        assertThat(rows("/operations" + QUERY + "&zoneId=centro")).hasSize(2);
        assertThat(rows("/operations" + QUERY + "&vehicleType=BIKE")).hasSize(2);
        assertThat(rows("/operations" + QUERY + "&zoneId=norte&vehicleType=SCOOTER")).isEmpty();
        // Un día entra si su comienzo (00:00) está en [from, to)
        assertThat(rows("/operations?from=2026-10-13T00:00:00Z&to=2026-10-14T00:00:00Z")).hasSize(2);
        assertThat(rows("/operations?from=2026-10-12T00:00:01Z&to=2026-10-13T00:00:00Z")).isEmpty();
    }

    @Test
    void invalidParametersAreA400() {
        for (String bad : List.of("?from=ayer", "?from=2026-10-14T00:00:00Z&to=2026-10-13T00:00:00Z",
                "?from=2026-01-01T00:00:00Z&to=2026-10-13T00:00:00Z", "?vehicleType=CAR", "?granularity=hour")) {
            ResponseEntity<Map> response = get("/operations" + bad, Role.ADMIN);
            assertThat(response.getStatusCode()).as(bad).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody()).as(bad).containsKey("message");
        }
    }

    private List<Map> rows(String path) {
        ResponseEntity<Map> response = get(path, Role.ADMIN);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (List<Map>) response.getBody().get("rows");
    }

    private ResponseEntity<Map> get(String path, Role role) {
        return rest.exchange(BASE + path, HttpMethod.GET, as(role, null), Map.class);
    }

    private ResponseEntity<Map> put(Object body, Role role) {
        return rest.exchange(BASE + "/marts/operations", HttpMethod.PUT, as(role, body), Map.class);
    }

    private HttpEntity<Object> as(Role role, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(tokens.generate("svc-marts", role));
        return new HttpEntity<>(body, headers);
    }

    private static Map window(Instant from, Instant to, Map... rows) {
        return Map.of("windowFrom", from.toString(), "windowTo", to.toString(), "dataUpTo", UP_TO.toString(), "rows",
                List.of(rows));
    }

    private static Map row(String day, String zone, String type, int hotspots, int created, int completed,
            int timed, long minutes) {
        return Map.of("day", day, "zoneId", zone, "vehicleType", type, "hotspots", hotspots, "ordersCreated", created,
                "ordersCompleted", completed, "completedTimed", timed, "delayMinutes", minutes);
    }
}
