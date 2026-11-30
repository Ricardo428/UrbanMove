package es.ulpgc.urbanmove.analytics.demand;

import static org.assertj.core.api.Assertions.assertThat;

import es.ulpgc.urbanmove.analytics.AbstractIntegrationTest;
import es.ulpgc.urbanmove.common.security.JwtTokenService;
import es.ulpgc.urbanmove.common.security.Role;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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

/**
 * Contrato en docs/apis/api-analytics.md (secciones 1, 2, 9 y 10). Los tests de la ventana usan la franja anterior a
 * la actual, que siempre cae dentro de los últimos 60 minutos aunque el reloj cruce un límite de franja durante el
 * test; los de la serie usan fechas fijas.
 */
@SuppressWarnings({"rawtypes", "unchecked"})
class DemandApiTest extends AbstractIntegrationTest {

    private static final String BASE = "/api/v1/analytics";
    private static final Instant UP_TO = Instant.parse("2026-10-13T15:59:40Z");

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenService tokens;

    /** El comienzo de la franja de 15 minutos en curso al empezar el test. */
    private Instant current;

    @BeforeEach
    void cleanAndFixTheTime() {
        jdbc.update("DELETE FROM mart_demand");
        jdbc.update("DELETE FROM mart_refresh");
        Instant now = Instant.now();
        current = Instant.ofEpochSecond(Math.floorDiv(now.getEpochSecond(), 900L) * 900L);
    }

    // ---- Quién puede ----

    @Test
    void everyEndpointNeedsAToken() {
        assertThat(rest.getForEntity(BASE + "/demand", Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(rest.getForEntity(BASE + "/demand/series", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(rest.getForEntity(BASE + "/marts", Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(rest.exchange(BASE + "/marts/demand", HttpMethod.PUT, new HttpEntity<>(emptyWindow()), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void onlyAnAdminCanQueryOrWrite() {
        for (Role role : List.of(Role.USER, Role.MAINTENANCE)) {
            assertThat(get("/demand", role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(get("/demand/series", role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(get("/marts", role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(put("demand", emptyWindow(), role).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    // ---- GET /demand?windowMinutes ----

    @Test
    void withoutAnyBuildTheWindowIsEmptyAndTheDataIsMarkedAsNeverBuilt() {
        ResponseEntity<Map> response = get("/demand", Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("dataUpTo", null);
        assertThat((List) response.getBody().get("zones")).isEmpty();
    }

    @Test
    void theWindowSumsReservationsAndRidesWithoutReservationPerZoneAndType() {
        Instant previous = current.minus(15, ChronoUnit.MINUTES);
        Instant before = previous.minus(15, ChronoUnit.MINUTES);
        put("demand", window(current.minus(2, ChronoUnit.HOURS), current, UP_TO,
                row(previous, "zone-centro", "SCOOTER", 8, 3),
                row(before, "zone-centro", "SCOOTER", 3, 0),
                row(previous, "zone-norte", "BIKE", 2, 0)), Role.ADMIN);

        ResponseEntity<Map> response = get("/demand?windowMinutes=60", Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map> zones = (List<Map>) response.getBody().get("zones");
        assertThat(zones).hasSize(2);
        // De más a menos peticiones
        assertThat(zones.get(0)).containsEntry("zoneId", "zone-centro").containsEntry("vehicleType", "SCOOTER")
                .containsEntry("reservations", 11).containsEntry("ridesWithoutReservation", 3)
                .containsEntry("requests", 14);
        assertThat(zones.get(1)).containsEntry("zoneId", "zone-norte").containsEntry("vehicleType", "BIKE")
                .containsEntry("requests", 2);
        assertThat(response.getBody()).containsEntry("dataUpTo", "2026-10-13T15:59:40Z");
    }

    @Test
    void theWindowReportedIsTheOneThatWasReallyUsed() {
        Map body = get("/demand?windowMinutes=60", Role.ADMIN).getBody();

        Instant start = Instant.parse((String) body.get("windowStart"));
        Instant end = Instant.parse((String) body.get("windowEnd"));
        assertThat(Duration.between(start, end)).isEqualTo(Duration.ofMinutes(60));
        // Acaba al final de la franja en curso y las dos puntas caen en un límite de franja
        assertThat(end.getEpochSecond() % 900).isZero();
        assertThat(end).isAfter(Instant.now().minusSeconds(1)).isBeforeOrEqualTo(Instant.now().plus(15, ChronoUnit.MINUTES));
    }

    @Test
    void theDefaultWindowIsSixtyMinutesAndOtherSizesAreRoundedUpToQuarterHours() {
        Map byDefault = get("/demand", Role.ADMIN).getBody();
        Map fifty = get("/demand?windowMinutes=50", Role.ADMIN).getBody();

        assertThat(spanMinutes(byDefault)).isEqualTo(60);
        assertThat(spanMinutes(fifty)).isEqualTo(60);
        assertThat(spanMinutes(get("/demand?windowMinutes=15", Role.ADMIN).getBody())).isEqualTo(15);
        assertThat(spanMinutes(get("/demand?windowMinutes=180", Role.ADMIN).getBody())).isEqualTo(180);
    }

    @Test
    void aWindowSizeOutsideTheRangeOrNotANumberIsA400() {
        for (String value : List.of("14", "181", "0", "-60", "abc", "")) {
            ResponseEntity<Map> response = get("/demand?windowMinutes=" + value, Role.ADMIN);

            assertThat(response.getStatusCode()).as("windowMinutes=%s", value).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody()).containsEntry("error", "BAD_REQUEST")
                    .containsEntry("message", "windowMinutes debe estar entre 15 y 180");
        }
    }

    @Test
    void requestsOfAnUnknownTypeAreLeftOutOfTheWindowButStayInTheSeries() {
        Instant previous = current.minus(15, ChronoUnit.MINUTES);
        put("demand", window(current.minus(2, ChronoUnit.HOURS), current, UP_TO,
                row(previous, "zone-centro", "UNKNOWN", 5, 0),
                row(previous, "zone-centro", "BIKE", 1, 0)), Role.ADMIN);

        List<Map> zones = (List<Map>) get("/demand", Role.ADMIN).getBody().get("zones");
        assertThat(zones).hasSize(1);
        assertThat(zones.get(0)).containsEntry("vehicleType", "BIKE");

        List<Map> rows = (List<Map>) get("/demand/series?from=" + current.minus(1, ChronoUnit.HOURS) + "&to="
                + current + "&granularity=15m", Role.ADMIN).getBody().get("rows");
        assertThat(rows).extracting(row -> row.get("vehicleType")).containsExactlyInAnyOrder("UNKNOWN", "BIKE");
    }

    @Test
    void aZoneAndTypeWithoutAnyRequestDoesNotAppear() {
        Instant previous = current.minus(15, ChronoUnit.MINUTES);
        put("demand", window(current.minus(2, ChronoUnit.HOURS), current, UP_TO,
                row(previous, "zone-quiet", "BIKE", 0, 0)), Role.ADMIN);

        assertThat((List) get("/demand", Role.ADMIN).getBody().get("zones")).isEmpty();
    }

    // ---- PUT /marts/demand ----

    @Test
    void writingAWindowReportsWhatWasWritten() {
        Instant from = current.minus(2, ChronoUnit.HOURS);

        ResponseEntity<Map> response = put("demand", window(from, current, UP_TO,
                row(current.minus(15, ChronoUnit.MINUTES), "zone-centro", "SCOOTER", 8, 3)), Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("mart", "demand").containsEntry("rowsWritten", 1)
                .containsEntry("windowFrom", from.toString()).containsEntry("windowTo", current.toString());
        assertThat(response.getBody().get("refreshedAt")).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mart_demand", Integer.class)).isEqualTo(1);
    }

    @Test
    void writingTheSameWindowTwiceLeavesTheSameResult() {
        Map body = window(current.minus(2, ChronoUnit.HOURS), current, UP_TO,
                row(current.minus(15, ChronoUnit.MINUTES), "zone-centro", "SCOOTER", 8, 3));

        put("demand", body, Role.ADMIN);
        put("demand", body, Role.ADMIN);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM mart_demand", Integer.class)).isEqualTo(1);
        List<Map> zones = (List<Map>) get("/demand", Role.ADMIN).getBody().get("zones");
        assertThat(zones.get(0)).containsEntry("requests", 11);
    }

    @Test
    void writingAWindowReplacesEverythingInsideItAndTouchesNothingOutside() {
        Instant from = current.minus(2, ChronoUnit.HOURS);
        Instant outside = current.minus(3, ChronoUnit.HOURS);
        put("demand", window(outside, from, UP_TO, row(outside, "zone-sur", "BIKE", 9, 9)), Role.ADMIN);
        put("demand", window(from, current, UP_TO,
                row(current.minus(30, ChronoUnit.MINUTES), "zone-centro", "SCOOTER", 4, 0),
                row(current.minus(15, ChronoUnit.MINUTES), "zone-centro", "SCOOTER", 8, 0)), Role.ADMIN);

        // La reconstrucción de esa ventana ya no trae la primera fila: tiene que desaparecer
        put("demand", window(from, current, UP_TO,
                row(current.minus(15, ChronoUnit.MINUTES), "zone-centro", "SCOOTER", 8, 0)), Role.ADMIN);

        assertThat(jdbc.queryForList("SELECT zone_id FROM mart_demand ORDER BY zone_id", String.class))
                .containsExactly("zone-centro", "zone-sur");
        assertThat(jdbc.queryForObject(
                "SELECT reservations FROM mart_demand WHERE zone_id = 'zone-centro'", Integer.class)).isEqualTo(8);
    }

    @Test
    void anEmptyListClearsTheWindow() {
        Instant from = current.minus(2, ChronoUnit.HOURS);
        put("demand", window(from, current, UP_TO,
                row(current.minus(15, ChronoUnit.MINUTES), "zone-centro", "BIKE", 1, 0)), Role.ADMIN);

        ResponseEntity<Map> response = put("demand", window(from, current, UP_TO), Role.ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("rowsWritten", 0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mart_demand", Integer.class)).isZero();
    }

    @Test
    void anInvalidRequestIsA400AndLeavesThePreviousWindowIntact() {
        Instant from = current.minus(2, ChronoUnit.HOURS);
        put("demand", window(from, current, UP_TO,
                row(current.minus(15, ChronoUnit.MINUTES), "zone-centro", "BIKE", 1, 0)), Role.ADMIN);
        Instant bucket = current.minus(15, ChronoUnit.MINUTES);

        List<Map> invalid = List.of(
                window(from, current, UP_TO, row(current, "z", "BIKE", 1, 0)),
                window(from, current, UP_TO, row(bucket.plusSeconds(60), "z", "BIKE", 1, 0)),
                window(from, current, UP_TO, row(bucket, "z", "CAR", 1, 0)),
                window(from, current, UP_TO, row(bucket, "z", "BIKE", -1, 0)),
                window(from, current, UP_TO, row(bucket, " ", "BIKE", 1, 0)),
                window(from, current, UP_TO, row(bucket, "z", "BIKE", 1, 0), row(bucket, "z", "BIKE", 2, 0)),
                window(current, from, UP_TO, row(bucket, "z", "BIKE", 1, 0)),
                Map.of("windowFrom", from.toString(), "windowTo", current.toString(), "rows", List.of()),
                Map.of("windowFrom", from.toString(), "windowTo", current.toString(),
                        "dataUpTo", UP_TO.toString(), "rows", "no es una lista"),
                Map.of("windowFrom", from.toString(), "windowTo", current.toString(),
                        "dataUpTo", UP_TO.toString(), "rows", List.of(Map.of("bucketStart", "ayer"))));
        for (Map body : invalid) {
            ResponseEntity<Map> response = put("demand", body, Role.ADMIN);

            assertThat(response.getStatusCode()).as("%s", body).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody()).containsEntry("error", "BAD_REQUEST");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mart_demand", Integer.class)).isEqualTo(1);
    }

    @Test
    void aWriteWithoutBodyIsA400() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(tokens.generate("svc-marts", Role.ADMIN));

        ResponseEntity<Map> response = rest.exchange(BASE + "/marts/demand", HttpMethod.PUT,
                new HttpEntity<>(headers), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void anUnknownMartAndAMartNotBuiltYetAreA400WithADifferentMessage() {
        ResponseEntity<Map> unknown = put("nonsense", emptyWindow(), Role.ADMIN);
        ResponseEntity<Map> notYet = put("reservations", emptyWindow(), Role.ADMIN);

        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((String) unknown.getBody().get("message")).contains("desconocido");
        assertThat(notYet.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((String) notYet.getBody().get("message")).contains("todavía no está disponible");
    }

    // ---- dataUpTo y estado de los marts ----

    @Test
    void dataUpToNeverGoesBackwards() {
        Instant from = current.minus(2, ChronoUnit.HOURS);
        put("demand", window(from, current, Instant.parse("2026-10-13T16:03:41Z")), Role.ADMIN);

        put("demand", window(from, current, Instant.parse("2026-10-13T16:00:00Z")), Role.ADMIN);

        assertThat(get("/demand", Role.ADMIN).getBody()).containsEntry("dataUpTo", "2026-10-13T16:03:41Z");
    }

    @Test
    void dataUpToAdvancesEvenWhenThereWereNoNewEvents() {
        Instant from = current.minus(2, ChronoUnit.HOURS);
        put("demand", window(from, current, Instant.parse("2026-10-13T16:00:00Z")), Role.ADMIN);

        put("demand", window(from, current, Instant.parse("2026-10-13T16:05:00Z")), Role.ADMIN);

        assertThat(get("/demand", Role.ADMIN).getBody()).containsEntry("dataUpTo", "2026-10-13T16:05:00Z");
    }

    @Test
    void theStatusOfTheMartsSaysWhenAndHowFarItWasBuilt() {
        Instant from = current.minus(2, ChronoUnit.HOURS);
        put("demand", window(from, current, UP_TO,
                row(current.minus(15, ChronoUnit.MINUTES), "zone-centro", "BIKE", 1, 0)), Role.ADMIN);

        ResponseEntity<List> response = rest.exchange(BASE + "/marts", HttpMethod.GET, as(Role.ADMIN, null),
                List.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(1);
        Map status = (Map) response.getBody().get(0);
        assertThat(status).containsEntry("mart", "mart_demand").containsEntry("dataUpTo", "2026-10-13T15:59:40Z")
                .containsEntry("windowFrom", from.toString()).containsEntry("windowTo", current.toString())
                .containsEntry("rowsWritten", 1);
        assertThat(status.get("refreshedAt")).isNotNull();
    }

    // ---- GET /demand/series ----

    @Test
    void theSeriesGroupsByTheRequestedGranularityInUtc() {
        Instant from = Instant.parse("2026-10-13T00:00:00Z");
        Instant to = Instant.parse("2026-10-15T00:00:00Z");
        put("demand", window(from, to, UP_TO,
                row("2026-10-13T10:00:00Z", "zone-centro", "SCOOTER", 2, 1),
                row("2026-10-13T10:15:00Z", "zone-centro", "SCOOTER", 3, 0),
                row("2026-10-13T23:45:00Z", "zone-centro", "SCOOTER", 1, 0),
                row("2026-10-14T00:00:00Z", "zone-centro", "SCOOTER", 4, 0),
                row("2026-10-14T10:00:00Z", "zone-norte", "BIKE", 7, 0)), Role.ADMIN);

        List<Map> perHour = rows("/demand/series?from=2026-10-13T00:00:00Z&to=2026-10-14T00:00:00Z&granularity=hour");
        List<Map> perDay = rows("/demand/series?from=2026-10-13T00:00:00Z&to=2026-10-15T00:00:00Z&granularity=day");
        List<Map> perQuarter = rows("/demand/series?from=2026-10-13T00:00:00Z&to=2026-10-14T00:00:00Z&granularity=15m");

        assertThat(perHour).hasSize(2);
        assertThat(perHour.get(0)).containsEntry("bucketStart", "2026-10-13T10:00:00Z")
                .containsEntry("reservations", 5).containsEntry("ridesWithoutReservation", 1)
                .containsEntry("requests", 6);
        // Un día por zona y tipo, ordenado por día y zona: el 13 de centro y el 14 de centro y de norte
        assertThat(perDay).hasSize(3);
        assertThat(perDay.get(0)).containsEntry("bucketStart", "2026-10-13T00:00:00Z").containsEntry("requests", 7);
        assertThat(perDay.get(1)).containsEntry("bucketStart", "2026-10-14T00:00:00Z")
                .containsEntry("zoneId", "zone-centro").containsEntry("requests", 4);
        assertThat(perDay.get(2)).containsEntry("bucketStart", "2026-10-14T00:00:00Z")
                .containsEntry("zoneId", "zone-norte").containsEntry("requests", 7);
        assertThat(perQuarter).hasSize(3);
    }

    @Test
    void theSeriesCanBeFilteredByZoneAndType() {
        Instant from = Instant.parse("2026-10-13T00:00:00Z");
        Instant to = Instant.parse("2026-10-14T00:00:00Z");
        put("demand", window(from, to, UP_TO,
                row("2026-10-13T10:00:00Z", "zone-centro", "SCOOTER", 2, 0),
                row("2026-10-13T10:00:00Z", "zone-centro", "BIKE", 3, 0),
                row("2026-10-13T10:00:00Z", "zone-norte", "BIKE", 4, 0)), Role.ADMIN);

        List<Map> byZone = rows("/demand/series?from=2026-10-13T00:00:00Z&to=2026-10-14T00:00:00Z&zoneId=zone-centro");
        List<Map> byType = rows("/demand/series?from=2026-10-13T00:00:00Z&to=2026-10-14T00:00:00Z&vehicleType=BIKE");

        assertThat(byZone).extracting(row -> row.get("zoneId")).containsOnly("zone-centro");
        assertThat(byZone).hasSize(2);
        assertThat(byType).extracting(row -> row.get("vehicleType")).containsOnly("BIKE");
        assertThat(byType).hasSize(2);
    }

    @Test
    void theSeriesTellsWhenTheDataWasBuilt() {
        put("demand", window(Instant.parse("2026-10-13T00:00:00Z"), Instant.parse("2026-10-14T00:00:00Z"), UP_TO),
                Role.ADMIN);

        Map body = get("/demand/series?from=2026-10-13T00:00:00Z&to=2026-10-14T00:00:00Z", Role.ADMIN).getBody();

        assertThat(body).containsEntry("granularity", "hour").containsEntry("dataUpTo", "2026-10-13T15:59:40Z");
        assertThat(body.get("dataAsOf")).isNotNull();
    }

    @Test
    void invalidSeriesParametersAreA400() {
        for (String query : List.of(
                "granularity=minute",
                "vehicleType=CAR",
                "from=ayer",
                "from=2026-10-14T00:00:00Z&to=2026-10-13T00:00:00Z",
                "from=2026-10-13T00:00:00Z&to=2026-10-13T00:00:00Z",
                "from=2026-01-01T00:00:00Z&to=2026-03-01T00:00:00Z")) {
            ResponseEntity<Map> response = get("/demand/series?" + query, Role.ADMIN);

            assertThat(response.getStatusCode()).as(query).isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    // ---- ayudas ----

    private List<Map> rows(String path) {
        ResponseEntity<Map> response = get(path, Role.ADMIN);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (List<Map>) response.getBody().get("rows");
    }

    private static long spanMinutes(Map body) {
        return Duration.between(Instant.parse((String) body.get("windowStart")),
                Instant.parse((String) body.get("windowEnd"))).toMinutes();
    }

    private ResponseEntity<Map> get(String path, Role role) {
        return rest.exchange(BASE + path, HttpMethod.GET, as(role, null), Map.class);
    }

    private ResponseEntity<Map> put(String mart, Object body, Role role) {
        return rest.exchange(BASE + "/marts/" + mart, HttpMethod.PUT, as(role, body), Map.class);
    }

    private HttpEntity<Object> as(Role role, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(tokens.generate("svc-marts", role));
        return new HttpEntity<>(body, headers);
    }

    private Map emptyWindow() {
        return window(current.minus(2, ChronoUnit.HOURS), current, UP_TO);
    }

    private static Map window(Instant from, Instant to, Instant dataUpTo, Map... rows) {
        return Map.of("windowFrom", from.toString(), "windowTo", to.toString(), "dataUpTo",
                dataUpTo.truncatedTo(ChronoUnit.SECONDS).toString(), "rows", List.of(rows));
    }

    private static Map row(Instant bucket, String zone, String type, int reservations, int rides) {
        return row(bucket.toString(), zone, type, reservations, rides);
    }

    private static Map row(String bucket, String zone, String type, int reservations, int rides) {
        return Map.of("bucketStart", bucket, "zoneId", zone, "vehicleType", type, "reservations", reservations,
                "ridesWithoutReservation", rides);
    }
}
