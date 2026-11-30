package es.ulpgc.urbanmove.lambdas.marts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MartsHandlerTest {

    private static final String SECRET = "clave-solo-para-tests-de-la-lambda-0123456789";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-20T10:07:00Z"), ZoneOffset.UTC);

    @Test
    void aSuccessfulRunReturnsItsSummary() throws IOException {
        InMemoryLakeReader lake = new InMemoryLakeReader();
        lake.setWatermark("2026-11-20T10:06:30Z");
        HttpServer analytics = server(200);
        try {
            MartsHandler handler = new MartsHandler(() -> lake, () -> client(analytics), CLOCK, 2);

            assertThat(handler.handleRequest(Map.of(), new TestContext())).contains("demand");
        } finally {
            analytics.stop(0);
        }
    }

    @Test
    void aRejectedMartMakesTheInvocationFail() throws IOException {
        InMemoryLakeReader lake = new InMemoryLakeReader();
        lake.setWatermark("2026-11-20T10:06:30Z");
        HttpServer analytics = server(503);
        try {
            MartsHandler handler = new MartsHandler(() -> lake, () -> client(analytics), CLOCK, 2);

            assertThatThrownBy(() -> handler.handleRequest(Map.of(), new TestContext()))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("demand");
        } finally {
            analytics.stop(0);
        }
    }

    @Test
    void waitingForTheRefinementIsNotAFailure() throws IOException {
        HttpServer analytics = server(200);
        try {
            MartsHandler handler = new MartsHandler(InMemoryLakeReader::new, () -> client(analytics), CLOCK, 2);

            assertThat(handler.handleRequest(Map.of(), new TestContext())).contains("refinado");
        } finally {
            analytics.stop(0);
        }
    }

    @Test
    void lookbackDaysComesFromTheEnvironmentAndIsValidated() {
        assertThat(MartsHandler.lookbackDays(null)).isEqualTo(2);
        assertThat(MartsHandler.lookbackDays("5")).isEqualTo(5);
        assertThatThrownBy(() -> MartsHandler.lookbackDays("0")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MartsHandler.lookbackDays("15")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MartsHandler.lookbackDays("dos")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MARTS_LOOKBACK_DAYS");
    }

    private static HttpServer server(int status) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] reply = "{}".getBytes();
            exchange.sendResponseHeaders(status, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static AnalyticsClient client(HttpServer server) {
        return new AnalyticsClient("http://127.0.0.1:" + server.getAddress().getPort(), SECRET,
                HttpClient.newHttpClient(), CLOCK);
    }
}
