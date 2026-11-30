package es.ulpgc.urbanmove.analytics.reservations;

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

/** Contrato en docs/apis/api-analytics.md, sección 4 (reservas) y 10 (escritura de la ventana de reservations). */
@SuppressWarnings({"rawtypes", "unchecked"})
class ReservationsApiTest extends AbstractIntegrationTest {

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
        jdbc.update("DELETE FROM mart_reservations");
        jdbc.update("DELETE FROM mart_refresh");
    }

    @Test
    void theEndpointNeedsAnAdminToken() {
        assertThat(rest.getForEntity(BASE + "/reservations", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        for (Role role : List.of(Role.USER, Role.MAINTENANCE)) {
            assertThat(get("/reservations", role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(put(window(FROM, TO), role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    @Test
    void writingAWindowReplacesTheDaysInsideAndKeepsTheOnesOutside() {
        put(window(FROM, TO, row("2026-10-12", "centro", "BIKE", 5, 1, 1, 1), row("2026-10-13", "centro", "BIKE", 4, 2, 0, 1)),
                Role.ADMIN);

        ResponseEntity<Map> second = put(window(Instant.parse("2026-10-13T00:00:00Z"), TO,
                row("2026-10-13", "norte", "SCOOTER", 3, 3, 0, 0)), Role.ADMIN);

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).containsEntry("mart", "reservations").containsEntry("rowsWritten", 1);
        List<Map> rows = rows("/reservations" + QUERY);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("day", "2026-10-12").containsEntry("zoneId", "centro");
        assertThat(rows.get(1)).containsEntry("day", "2026-10-13").containsEntry("zoneId", "norte");
    }

    @Test
    void repeatingTheSameRequestLeavesTheSameResultAndAnEmptyWindowClearsTheDays() {
        Map body = window(FROM, TO, row("2026-10-13", "centro", "BIKE", 4, 2, 0, 1));

        put(body, Role.ADMIN);
        put(body, Role.ADMIN);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mart_reservations", Integer.class)).isEqualTo(1);

        assertThat(put(window(FROM, TO), Role.ADMIN).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rows("/reservations" + QUERY)).isEmpty();
    }

    @Test
    void anInvalidRequestIsA400AndLeavesThePreviousWindowAsItWas() {
        put(window(FROM, TO, row("2026-10-13", "centro", "BIKE", 4, 2, 0, 1)), Role.ADMIN);

        ResponseEntity<Map> notWholeDays = put(window(Instant.parse("2026-10-12T10:00:00Z"), TO,
                row("2026-10-13", "centro", "BIKE", 9, 0, 0, 0)), Role.ADMIN);
        ResponseEntity<Map> tooManyOutcomes = put(window(FROM, TO, row("2026-10-13", "centro", "BIKE", 2, 2, 2, 2)),
                Role.ADMIN);
        ResponseEntity<Map> badDay = put(Map.of("windowFrom", FROM.toString(), "windowTo", TO.toString(), "dataUpTo",
                UP_TO.toString(), "rows", List.of(Map.of("day", "ayer"))), Role.ADMIN);

        assertThat(notWholeDays.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(tooManyOutcomes.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badDay.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(rows("/reservations" + QUERY)).hasSize(1);
        assertThat(rows("/reservations" + QUERY).get(0)).containsEntry("created", 4);
    }

    @Test
    void theResponseDerivesThePendingAndTheExpiredRate() {
        put(window(FROM, TO, row("2026-10-13", "centro", "SCOOTER", 20, 12, 3, 4)), Role.ADMIN);

        ResponseEntity<Map> response = get("/reservations" + QUERY, Role.ADMIN);

        assertThat(response.getBody()).containsEntry("granularity", "day").containsEntry("dataUpTo", "2026-10-13T15:59:40Z");
        assertThat(response.getBody().get("dataAsOf")).isNotNull();
        Map row = ((List<Map>) response.getBody().get("rows")).get(0);
        assertThat(row).containsEntry("created", 20).containsEntry("used", 12).containsEntry("cancelled", 3)
                .containsEntry("expired", 4).containsEntry("pending", 1);
        assertThat(new BigDecimal(row.get("expiredRate").toString())).isEqualByComparingTo("0.2");
    }

    @Test
    void withoutAnyBuildTheListIsEmptyAndTheDataIsMarkedAsNeverBuilt() {
        ResponseEntity<Map> response = get("/reservations" + QUERY, Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("dataAsOf", null).containsEntry("dataUpTo", null);
        assertThat((List) response.getBody().get("rows")).isEmpty();
    }

    @Test
    void filtersAndTheIntervalWorkOnTheStartOfTheDay() {
        put(window(FROM, TO, row("2026-10-12", "centro", "BIKE", 5, 1, 1, 1), row("2026-10-13", "centro", "SCOOTER", 4, 2, 0, 1),
                row("2026-10-13", "norte", "BIKE", 2, 0, 0, 0)), Role.ADMIN);

        assertThat(rows("/reservations" + QUERY + "&zoneId=centro")).hasSize(2);
        assertThat(rows("/reservations" + QUERY + "&vehicleType=BIKE")).hasSize(2);
        assertThat(rows("/reservations" + QUERY + "&zoneId=norte&vehicleType=SCOOTER")).isEmpty();
        // Un día entra si su comienzo (00:00) está en [from, to)
        assertThat(rows("/reservations?from=2026-10-13T00:00:00Z&to=2026-10-14T00:00:00Z")).hasSize(2);
        assertThat(rows("/reservations?from=2026-10-12T00:00:01Z&to=2026-10-13T00:00:00Z")).isEmpty();
    }

    @Test
    void invalidParametersAreA400() {
        for (String bad : List.of("?from=ayer", "?from=2026-10-14T00:00:00Z&to=2026-10-13T00:00:00Z",
                "?from=2026-01-01T00:00:00Z&to=2026-10-13T00:00:00Z", "?vehicleType=CAR", "?granularity=hour")) {
            ResponseEntity<Map> response = get("/reservations" + bad, Role.ADMIN);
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
        return rest.exchange(BASE + "/marts/reservations", HttpMethod.PUT, as(role, body), Map.class);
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

    private static Map row(String day, String zone, String type, int created, int used, int cancelled, int expired) {
        return Map.of("day", day, "zoneId", zone, "vehicleType", type, "created", created, "used", used,
                "cancelled", cancelled, "expired", expired);
    }
}
