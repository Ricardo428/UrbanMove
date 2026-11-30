package es.ulpgc.urbanmove.analytics.maintenance;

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

/** Contrato en docs/apis/api-analytics.md, sección 5 (mantenimiento) y 10 (escritura de la ventana de maintenance). */
@SuppressWarnings({"rawtypes", "unchecked"})
class MaintenanceApiTest extends AbstractIntegrationTest {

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
        jdbc.update("DELETE FROM mart_maintenance");
        jdbc.update("DELETE FROM mart_refresh");
    }

    @Test
    void theEndpointNeedsAnAdminToken() {
        assertThat(rest.getForEntity(BASE + "/maintenance", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        for (Role role : List.of(Role.USER, Role.MAINTENANCE)) {
            assertThat(get("/maintenance", role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(put(window(FROM, TO), role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    @Test
    void writingAWindowReplacesTheDaysInsideAndKeepsTheOnesOutside() {
        put(window(FROM, TO, row("2026-10-12", "FAULT", 1, 1, 1, 1, 60), row("2026-10-13", "FAULT", 2, 2, 0, 0, 0)),
                Role.ADMIN);

        ResponseEntity<Map> second = put(window(Instant.parse("2026-10-13T00:00:00Z"), TO,
                row("2026-10-13", "USAGE", 3, 3, 0, 0, 0)), Role.ADMIN);

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).containsEntry("mart", "maintenance").containsEntry("rowsWritten", 1);
        List<Map> rows = rows("/maintenance" + QUERY);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("day", "2026-10-12").containsEntry("reason", "FAULT");
        assertThat(rows.get(1)).containsEntry("day", "2026-10-13").containsEntry("reason", "USAGE");
    }

    @Test
    void repeatingTheSameRequestLeavesTheSameResultAndAnEmptyWindowClearsTheDays() {
        Map body = window(FROM, TO, row("2026-10-13", "FAULT", 2, 2, 0, 0, 0));

        put(body, Role.ADMIN);
        put(body, Role.ADMIN);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mart_maintenance", Integer.class)).isEqualTo(1);

        assertThat(put(window(FROM, TO), Role.ADMIN).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rows("/maintenance" + QUERY)).isEmpty();
    }

    @Test
    void anInvalidRequestIsA400AndLeavesThePreviousWindowAsItWas() {
        put(window(FROM, TO, row("2026-10-13", "FAULT", 2, 2, 0, 0, 0)), Role.ADMIN);

        ResponseEntity<Map> notWholeDays = put(window(Instant.parse("2026-10-12T10:00:00Z"), TO,
                row("2026-10-13", "FAULT", 9, 0, 0, 0, 0)), Role.ADMIN);
        ResponseEntity<Map> tooManyTimed = put(window(FROM, TO, row("2026-10-13", "FAULT", 2, 2, 1, 2, 10)), Role.ADMIN);
        ResponseEntity<Map> badReason = put(window(FROM, TO, row("2026-10-13", "BROKEN", 1, 0, 0, 0, 0)), Role.ADMIN);
        ResponseEntity<Map> badDay = put(Map.of("windowFrom", FROM.toString(), "windowTo", TO.toString(), "dataUpTo",
                UP_TO.toString(), "rows", List.of(Map.of("day", "ayer"))), Role.ADMIN);

        assertThat(notWholeDays.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(tooManyTimed.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badReason.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badDay.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(rows("/maintenance" + QUERY)).hasSize(1);
        assertThat(rows("/maintenance" + QUERY).get(0)).containsEntry("detected", 2);
    }

    @Test
    void theResponseDerivesTheAverageHoursOrNullWhenNothingWasReturnedWithKnownWithdrawal() {
        put(window(FROM, TO, row("2026-10-13", "BATTERY_LOW", 6, 5, 4, 4, 768), row("2026-10-13", "FAULT", 1, 1, 0, 0, 0),
                row("2026-10-13", "UNKNOWN", 0, 0, 2, 0, 0)), Role.ADMIN);

        ResponseEntity<Map> response = get("/maintenance" + QUERY, Role.ADMIN);

        assertThat(response.getBody()).containsEntry("granularity", "day").containsEntry("dataUpTo", "2026-10-13T15:59:40Z");
        assertThat(response.getBody().get("dataAsOf")).isNotNull();
        List<Map> rows = (List<Map>) response.getBody().get("rows");
        assertThat(rows).hasSize(3);
        // Orden por día y motivo: BATTERY_LOW, FAULT, UNKNOWN
        assertThat(rows.get(0)).containsEntry("reason", "BATTERY_LOW").containsEntry("detected", 6)
                .containsEntry("withdrawn", 5).containsEntry("returned", 4);
        assertThat(new BigDecimal(rows.get(0).get("avgHoursOutOfService").toString())).isEqualByComparingTo("3.2");
        assertThat(rows.get(1)).containsEntry("avgHoursOutOfService", null);
        assertThat(rows.get(2)).containsEntry("avgHoursOutOfService", null);
    }

    @Test
    void withoutAnyBuildTheListIsEmptyAndTheDataIsMarkedAsNeverBuilt() {
        ResponseEntity<Map> response = get("/maintenance" + QUERY, Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("dataAsOf", null).containsEntry("dataUpTo", null);
        assertThat((List) response.getBody().get("rows")).isEmpty();
    }

    @Test
    void theReasonFilterAndTheIntervalWorkAndZoneAndTypeAreIgnored() {
        put(window(FROM, TO, row("2026-10-12", "FAULT", 1, 1, 1, 1, 60), row("2026-10-13", "BATTERY_LOW", 4, 2, 0, 0, 0),
                row("2026-10-13", "FAULT", 2, 0, 0, 0, 0)), Role.ADMIN);

        assertThat(rows("/maintenance" + QUERY + "&reason=FAULT")).hasSize(2);
        assertThat(rows("/maintenance" + QUERY + "&reason=USAGE")).isEmpty();
        assertThat(rows("/maintenance" + QUERY + "&zoneId=centro&vehicleType=BIKE")).hasSize(3);
        // Un día entra si su comienzo (00:00) está en [from, to)
        assertThat(rows("/maintenance?from=2026-10-13T00:00:00Z&to=2026-10-14T00:00:00Z")).hasSize(2);
        assertThat(rows("/maintenance?from=2026-10-12T00:00:01Z&to=2026-10-13T00:00:00Z")).isEmpty();
    }

    @Test
    void invalidParametersAreA400() {
        for (String bad : List.of("?from=ayer", "?from=2026-10-14T00:00:00Z&to=2026-10-13T00:00:00Z",
                "?from=2026-01-01T00:00:00Z&to=2026-10-13T00:00:00Z", "?reason=BROKEN", "?granularity=hour")) {
            ResponseEntity<Map> response = get("/maintenance" + bad, Role.ADMIN);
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
        return rest.exchange(BASE + "/marts/maintenance", HttpMethod.PUT, as(role, body), Map.class);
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

    private static Map row(String day, String reason, int detected, int withdrawn, int returned, int returnedTimed,
            long minutes) {
        return Map.of("day", day, "reason", reason, "detected", detected, "withdrawn", withdrawn, "returned", returned,
                "returnedTimed", returnedTimed, "outOfServiceMinutes", minutes);
    }
}
