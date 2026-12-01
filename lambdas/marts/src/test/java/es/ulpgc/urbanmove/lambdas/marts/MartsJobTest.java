package es.ulpgc.urbanmove.lambdas.marts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Prueba la lógica de la Lambda contra un servidor HTTP local que hace de analytics. */
class MartsJobTest {

    private static final String SECRET = "clave-solo-para-tests-de-la-lambda-0123456789";
    private static final Instant NOW = Instant.parse("2026-11-20T10:07:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer analytics;
    private final InMemoryLakeReader lake = new InMemoryLakeReader();
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private final List<String> authorizations = Collections.synchronizedList(new ArrayList<>());
    private final List<String> bodies = Collections.synchronizedList(new ArrayList<>());
    private volatile int status = 200;

    @BeforeEach
    void startAnalytics() throws IOException {
        analytics = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        analytics.createContext("/api/v1/analytics/marts/", this::handle);
        analytics.start();
    }

    @AfterEach
    void stopAnalytics() {
        analytics.stop(0);
    }

    @Test
    void sendsTheDemandWindowWithTheWatermarkOfTheRefinement() throws Exception {
        lake.setWatermark("2026-11-20T10:06:30Z");
        lake.addDemand("2026-11-20", "res-1", "RESERVATION", "centro", "BIKE", "2026-11-20T09:01:00Z");

        MartsJob.Result result = job().run(message -> { });

        assertThat(result.written()).containsExactly("demand", "rides", "reservations", "maintenance",
                "operations");
        assertThat(result.failed()).isEmpty();
        assertThat(requests).containsExactly("PUT /api/v1/analytics/marts/demand", "PUT /api/v1/analytics/marts/rides",
                "PUT /api/v1/analytics/marts/reservations", "PUT /api/v1/analytics/marts/maintenance",
                "PUT /api/v1/analytics/marts/operations");
        JsonNode body = JSON.readTree(bodies.get(0));
        assertThat(body.get("windowFrom").asText()).isEqualTo("2026-11-19T00:00:00Z");
        assertThat(body.get("windowTo").asText()).isEqualTo("2026-11-20T10:15:00Z");
        assertThat(body.get("dataUpTo").asText()).isEqualTo("2026-11-20T10:06:30Z");
        assertThat(body.get("rows").size()).isEqualTo(1);
        assertThat(body.get("rows").get(0).get("reservations").asInt()).isEqualTo(1);
    }

    @Test
    void signsAShortLivedAdminServiceToken() throws Exception {
        lake.setWatermark("2026-11-20T10:06:30Z");

        job().run(message -> { });

        JsonNode claims = verifiedClaims(authorizations.get(0).substring("Bearer ".length()));
        assertThat(claims.get("sub").asText()).isEqualTo("svc-marts");
        assertThat(claims.get("role").asText()).isEqualTo("ADMIN");
        assertThat(claims.get("exp").asLong() - claims.get("iat").asLong()).isEqualTo(180L);
    }

    @Test
    void anEmptyCuratedStillRefreshesTheWindowSoOldRowsDisappear() throws Exception {
        lake.setWatermark("2026-11-20T10:06:30Z");

        job().run(message -> { });

        assertThat(JSON.readTree(bodies.get(0)).get("rows").size()).isZero();
    }

    @Test
    void doesNothingUntilTheRefinementHasLeftItsWatermark() {
        lake.addDemand("2026-11-20", "res-1", "RESERVATION", "centro", "BIKE", "2026-11-20T09:01:00Z");

        MartsJob.Result result = job().run(message -> { });

        assertThat(result.waitingForRefinement()).isTrue();
        assertThat(result.failed()).isEmpty();
        assertThat(requests).isEmpty();
    }

    @Test
    void anUnreadableWatermarkIsAnErrorNotAWait() {
        lake.objects.put("curated/_meta/refinement.json", "{\"refinedUpTo\":\"ayer\"}");

        assertThatThrownBy(() -> job().run(message -> { })).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("marca");
    }

    @Test
    void whenAnalyticsRejectsTheWindowTheRunReportsItAndKeepsGoing() {
        lake.setWatermark("2026-11-20T10:06:30Z");
        status = 400;

        MartsJob.Result result = job().run(message -> { });

        assertThat(result.written()).isEmpty();
        assertThat(result.failed()).hasSize(5);
        assertThat(result.failed().get(0)).contains("demand").contains("HTTP 400");
    }

    @Test
    void whenAnalyticsIsDownTheRunReportsIt() {
        lake.setWatermark("2026-11-20T10:06:30Z");
        // Nadie escucha en el puerto 1: la conexión se rechaza.
        AnalyticsClient down = new AnalyticsClient("http://127.0.0.1:1", SECRET, HttpClient.newHttpClient(),
                Clock.fixed(NOW, ZoneOffset.UTC));

        MartsJob.Result result = new MartsJob(lake, down, MartsJob.defaultMarts(), Clock.fixed(NOW, ZoneOffset.UTC), 2)
                .run(message -> { });

        assertThat(result.failed()).hasSize(5);
        assertThat(result.failed().get(0)).contains("analytics");
    }

    @Test
    void requiresTheUrlAndASufficientlyLongSecret() {
        HttpClient http = HttpClient.newHttpClient();
        assertThatThrownBy(() -> new AnalyticsClient(null, SECRET, http, Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ANALYTICS_URL");
        assertThatThrownBy(() -> new AnalyticsClient("http://localhost", "corta", http, Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("URBANMOVE_JWT_SECRET");
    }

    private MartsJob job() {
        return new MartsJob(lake, client(), MartsJob.defaultMarts(), Clock.fixed(NOW, ZoneOffset.UTC), 2);
    }

    private AnalyticsClient client() {
        return new AnalyticsClient("http://127.0.0.1:" + analytics.getAddress().getPort(), SECRET,
                HttpClient.newHttpClient(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
        authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
        bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        byte[] reply = (status == 200 ? "{}" : "{\"message\":\"no\"}").getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, reply.length);
        exchange.getResponseBody().write(reply);
        exchange.close();
    }

    /** Comprueba la firma HS256 con el secreto compartido y devuelve el cuerpo del token. */
    private static JsonNode verifiedClaims(String token) throws Exception {
        String[] parts = token.split("\\.");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] expected = mac.doFinal((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
        assertThat(MessageDigest.isEqual(expected, Base64.getUrlDecoder().decode(parts[2]))).isTrue();
        return JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
    }
}
