package es.ulpgc.urbanmove.analytics.rides;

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

/** Contrato en docs/apis/api-analytics.md, sección 3 (viajes) y 10 (escritura de la ventana de rides). */
@SuppressWarnings({"rawtypes", "unchecked"})
class RidesApiTest extends AbstractIntegrationTest {

    private static final String BASE = "/api/v1/analytics";
    private static final Instant FROM = Instant.parse("2026-10-13T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-14T00:00:00Z");
    private static final Instant UP_TO = Instant.parse("2026-10-13T15:59:40Z");
    private static final String QUERY = "?from=2026-10-13T00:00:00Z&to=2026-10-14T00:00:00Z";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenService tokens;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM mart_rides");
        jdbc.update("DELETE FROM mart_refresh");
    }

    // ---- Quién puede ----

    @Test
    void theEndpointNeedsAnAdminToken() {
        assertThat(rest.getForEntity(BASE + "/rides", Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        for (Role role : List.of(Role.USER, Role.MAINTENANCE)) {
            assertThat(get("/rides", role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(put(emptyWindow(), role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    // ---- Escritura ----

    @Test
    void writingAWindowReplacesWhatWasInsideAndKeepsWhatWasOutside() {
        put(window(FROM, TO, row("2026-10-13T09:00:00Z", "centro", "norte", "BIKE", 2, 40, "4.00"),
                row("2026-10-13T10:00:00Z", "centro", "norte", "BIKE", 1, 10, "1.00")), Role.ADMIN);

        ResponseEntity<Map> second = put(window(Instant.parse("2026-10-13T10:00:00Z"), TO,
                row("2026-10-13T10:00:00Z", "norte", "centro", "SCOOTER", 5, 50, "9.50")), Role.ADMIN);

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).containsEntry("mart", "rides").containsEntry("rowsWritten", 1);
        List<Map> rows = rows("/rides" + QUERY);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("bucketStart", "2026-10-13T09:00:00Z").containsEntry("rides", 2);
        assertThat(rows.get(1)).containsEntry("originZoneId", "norte").containsEntry("rides", 5);
    }

    @Test
    void repeatingTheSameRequestLeavesTheSameResult() {
        Map body = window(FROM, TO, row("2026-10-13T09:00:00Z", "centro", "norte", "BIKE", 2, 40, "4.00"));

        put(body, Role.ADMIN);
        put(body, Role.ADMIN);

        assertThat(rows("/rides" + QUERY)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mart_rides", Integer.class)).isEqualTo(1);
    }

    @Test
    void anEmptyWindowClearsTheRowsInsideIt() {
        put(window(FROM, TO, row("2026-10-13T09:00:00Z", "centro", "norte", "BIKE", 2, 40, "4.00")), Role.ADMIN);

        assertThat(put(window(FROM, TO), Role.ADMIN).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(rows("/rides" + QUERY)).isEmpty();
    }

    @Test
    void anInvalidRequestIsA400AndLeavesThePreviousWindowAsItWas() {
        put(window(FROM, TO, row("2026-10-13T09:00:00Z", "centro", "norte", "BIKE", 2, 40, "4.00")), Role.ADMIN);

        ResponseEntity<Map> badMinute = put(window(FROM, TO,
                row("2026-10-13T10:00:00Z", "centro", "norte", "BIKE", 1, 10, "1.00"),
                row("2026-10-13T11:30:00Z", "centro", "norte", "BIKE", 1, 10, "1.00")), Role.ADMIN);
        ResponseEntity<Map> badCost = put(window(FROM, TO,
                row("2026-10-13T10:00:00Z", "centro", "norte", "BIKE", 1, 10, "1.005")), Role.ADMIN);
        ResponseEntity<Map> badShape = put(Map.of("windowFrom", FROM.toString(), "windowTo", TO.toString(), "dataUpTo",
                UP_TO.toString(), "rows", List.of(Map.of("bucketStart", "ayer"))), Role.ADMIN);

        assertThat(badMinute.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badCost.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badShape.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(rows("/rides" + QUERY)).hasSize(1);
        assertThat(rows("/rides" + QUERY).get(0)).containsEntry("rides", 2);
    }

    @Test
    void theRefreshStatusOfTheRidesMartIsRecorded() {
        put(window(FROM, TO, row("2026-10-13T09:00:00Z", "centro", "norte", "BIKE", 2, 40, "4.00")), Role.ADMIN);

        ResponseEntity<Map> response = get("/rides" + QUERY, Role.ADMIN);

        assertThat(response.getBody()).containsEntry("dataUpTo", "2026-10-13T15:59:40Z");
        assertThat(response.getBody().get("dataAsOf")).isNotNull();
        List<Map> status = rest.exchange(BASE + "/marts", HttpMethod.GET, as(Role.ADMIN, null), List.class).getBody();
        assertThat(status).hasSize(1);
        assertThat(status.get(0)).containsEntry("mart", "mart_rides").containsEntry("rowsWritten", 1);
    }

    // ---- Consulta por franja ----

    @Test
    void withoutAnyBuildTheListIsEmptyAndTheDataIsMarkedAsNeverBuilt() {
        ResponseEntity<Map> response = get("/rides" + QUERY, Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("dataAsOf", null).containsEntry("dataUpTo", null)
                .containsEntry("granularity", "hour");
        assertThat((List) response.getBody().get("rows")).isEmpty();
    }

    @Test
    void theHourSeriesDerivesTheAverageDurationAndKeepsTheCost() {
        put(window(FROM, TO, row("2026-10-13T11:00:00Z", "centro", "norte", "SCOOTER", 3, 82, "21.50")), Role.ADMIN);

        Map row = rows("/rides" + QUERY).get(0);

        assertThat(row).containsEntry("bucketStart", "2026-10-13T11:00:00Z")
                .containsEntry("originZoneId", "centro").containsEntry("destinationZoneId", "norte")
                .containsEntry("vehicleType", "SCOOTER").containsEntry("rides", 3);
        assertThat(new BigDecimal(row.get("avgDurationMinutes").toString())).isEqualByComparingTo("27.3");
        assertThat(new BigDecimal(row.get("totalCost").toString())).isEqualByComparingTo("21.50");
    }

    @Test
    void theDaySeriesAddsTheHoursOfTheSameRouteAndType() {
        put(window(FROM, TO, row("2026-10-13T09:00:00Z", "centro", "norte", "BIKE", 2, 40, "4.00"),
                row("2026-10-13T17:00:00Z", "centro", "norte", "BIKE", 1, 20, "2.00"),
                row("2026-10-13T17:00:00Z", "centro", "norte", "SCOOTER", 1, 5, "1.00")), Role.ADMIN);

        List<Map> rows = rows("/rides" + QUERY + "&granularity=day");

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("bucketStart", "2026-10-13T00:00:00Z").containsEntry("vehicleType", "BIKE")
                .containsEntry("rides", 3);
        assertThat(new BigDecimal(rows.get(0).get("avgDurationMinutes").toString())).isEqualByComparingTo("20.0");
        assertThat(new BigDecimal(rows.get(0).get("totalCost").toString())).isEqualByComparingTo("6.00");
    }

    @Test
    void zoneFilterUsesTheOriginAndTypeFilterWorks() {
        put(window(FROM, TO, row("2026-10-13T09:00:00Z", "centro", "norte", "BIKE", 2, 40, "4.00"),
                row("2026-10-13T09:00:00Z", "norte", "centro", "BIKE", 1, 20, "2.00"),
                row("2026-10-13T09:00:00Z", "centro", "sur", "SCOOTER", 1, 5, "1.00")), Role.ADMIN);

        assertThat(rows("/rides" + QUERY + "&zoneId=centro")).hasSize(2);
        assertThat(rows("/rides" + QUERY + "&zoneId=sur")).isEmpty();
        assertThat(rows("/rides" + QUERY + "&vehicleType=SCOOTER")).hasSize(1);
        assertThat(rows("/rides" + QUERY + "&zoneId=centro&vehicleType=BIKE")).hasSize(1);
    }

    @Test
    void theIntervalIsClosedOnTheLeftAndOpenOnTheRight() {
        put(window(FROM, TO, row("2026-10-13T09:00:00Z", "centro", "norte", "BIKE", 2, 40, "4.00"),
                row("2026-10-13T10:00:00Z", "centro", "norte", "BIKE", 1, 20, "2.00")), Role.ADMIN);

        assertThat(rows("/rides?from=2026-10-13T09:00:00Z&to=2026-10-13T10:00:00Z")).hasSize(1);
        assertThat(rows("/rides?from=2026-10-13T09:00:01Z&to=2026-10-13T10:00:01Z")).hasSize(1);
    }

    // ---- Rutas ----

    @Test
    void groupByRouteSortsTheOriginDestinationPairsByNumberOfRides() {
        put(window(FROM, TO, row("2026-10-13T09:00:00Z", "centro", "norte", "BIKE", 2, 40, "4.00"),
                row("2026-10-13T10:00:00Z", "centro", "norte", "SCOOTER", 3, 60, "7.00"),
                row("2026-10-13T10:00:00Z", "norte", "centro", "BIKE", 4, 40, "5.00"),
                row("2026-10-13T11:00:00Z", "sur", "centro", "BIKE", 1, 5, "1.00")), Role.ADMIN);

        ResponseEntity<Map> response = get("/rides" + QUERY + "&groupBy=route", Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("groupBy", "route");
        List<Map> rows = (List<Map>) response.getBody().get("rows");
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0)).containsEntry("originZoneId", "centro").containsEntry("destinationZoneId", "norte")
                .containsEntry("rides", 5);
        assertThat(rows.get(0)).doesNotContainKey("bucketStart").doesNotContainKey("vehicleType");
        assertThat(new BigDecimal(rows.get(0).get("avgDurationMinutes").toString())).isEqualByComparingTo("20.0");
        assertThat(new BigDecimal(rows.get(0).get("totalCost").toString())).isEqualByComparingTo("11.00");
        assertThat(rows.get(1)).containsEntry("originZoneId", "norte").containsEntry("rides", 4);
        assertThat(rows.get(2)).containsEntry("originZoneId", "sur");
    }

    @Test
    void groupByRouteHonoursTheLimitAndTheFilters() {
        put(window(FROM, TO, row("2026-10-13T09:00:00Z", "centro", "norte", "BIKE", 2, 40, "4.00"),
                row("2026-10-13T10:00:00Z", "norte", "centro", "SCOOTER", 4, 40, "5.00"),
                row("2026-10-13T11:00:00Z", "sur", "centro", "BIKE", 1, 5, "1.00")), Role.ADMIN);

        assertThat(rows("/rides" + QUERY + "&groupBy=route&limit=1")).hasSize(1);
        assertThat(rows("/rides" + QUERY + "&groupBy=route&limit=1").get(0)).containsEntry("rides", 4);
        assertThat(rows("/rides" + QUERY + "&groupBy=route&vehicleType=BIKE")).hasSize(2);
    }

    // ---- Parámetros inválidos ----

    @Test
    void invalidParametersAreA400() {
        for (String bad : List.of("?from=ayer", "?from=2026-10-14T00:00:00Z&to=2026-10-13T00:00:00Z",
                "?from=2026-01-01T00:00:00Z&to=2026-10-13T00:00:00Z", "?vehicleType=CAR", "?vehicleType=UNKNOWN",
                "?granularity=15m", "?granularity=week", "?groupBy=zone", "?limit=5", "?groupBy=route&limit=0",
                "?groupBy=route&limit=51", "?groupBy=route&limit=muchos")) {
            ResponseEntity<Map> response = get("/rides" + bad, Role.ADMIN);
            assertThat(response.getStatusCode()).as(bad).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody()).as(bad).containsKey("message");
        }
    }

    // ---- ayudas ----

    private List<Map> rows(String path) {
        ResponseEntity<Map> response = get(path, Role.ADMIN);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (List<Map>) response.getBody().get("rows");
    }

    private ResponseEntity<Map> get(String path, Role role) {
        return rest.exchange(BASE + path, HttpMethod.GET, as(role, null), Map.class);
    }

    private ResponseEntity<Map> put(Object body, Role role) {
        return rest.exchange(BASE + "/marts/rides", HttpMethod.PUT, as(role, body), Map.class);
    }

    private HttpEntity<Object> as(Role role, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(tokens.generate("svc-marts", role));
        return new HttpEntity<>(body, headers);
    }

    private static Map emptyWindow() {
        return window(FROM, TO);
    }

    private static Map window(Instant from, Instant to, Map... rows) {
        return Map.of("windowFrom", from.toString(), "windowTo", to.toString(), "dataUpTo", UP_TO.toString(), "rows",
                List.of(rows));
    }

    private static Map row(String bucket, String origin, String destination, String type, int rides, int duration,
            String cost) {
        return Map.of("bucketStart", bucket, "originZoneId", origin, "destinationZoneId", destination, "vehicleType", type,
                "rides", rides, "totalDurationMinutes", duration, "totalCost", new BigDecimal(cost));
    }
}
