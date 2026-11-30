package es.ulpgc.urbanmove.lambdas.marts;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import javax.crypto.SecretKey;

/**
 * Escribe las ventanas de los marts en Analytics con {@code PUT /api/v1/analytics/marts/{mart}}. Firma un token de
 * servicio ADMIN con el secreto compartido (ADR-006) y nunca toca la base de datos de Analytics: es suya
 * (docs/data-ownership.md).
 */
final class AnalyticsClient {

    static final String SERVICE_USER = "svc-marts";
    static final String CORRELATION_HEADER = "X-Correlation-Id";
    /** Más que el timeout de la Lambda, para que el token no caduque a mitad de una ejecución; si se filtrara, valdría pocos minutos. */
    static final Duration TOKEN_TTL = Duration.ofMinutes(3);
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
    private static final int MIN_SECRET_BYTES = 32;

    private final String baseUrl;
    private final SecretKey key;
    private final HttpClient http;
    private final Clock clock;

    AnalyticsClient(String analyticsUrl, String jwtSecret, HttpClient http, Clock clock) {
        if (analyticsUrl == null || analyticsUrl.isBlank()) {
            throw new IllegalStateException("Falta la variable de entorno ANALYTICS_URL");
        }
        if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "URBANMOVE_JWT_SECRET falta o tiene menos de " + MIN_SECRET_BYTES + " caracteres");
        }
        this.baseUrl = analyticsUrl.endsWith("/") ? analyticsUrl.substring(0, analyticsUrl.length() - 1) : analyticsUrl;
        this.key = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        this.http = http;
        this.clock = clock;
    }

    static AnalyticsClient fromEnvironment() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        return new AnalyticsClient(System.getenv("ANALYTICS_URL"), System.getenv("URBANMOVE_JWT_SECRET"), client,
                Clock.systemUTC());
    }

    /** Sustituye la ventana del mart. Lanza IllegalStateException si Analytics no responde o no la acepta. */
    void putWindow(String mart, ObjectNode body, String correlationId) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/v1/analytics/marts/" + mart))
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + serviceToken())
                .header("Content-Type", "application/json")
                .header(CORRELATION_HEADER, correlationId)
                .PUT(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo llamar a analytics: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Ejecución interrumpida", e);
        }
        if (response.statusCode() != 200) {
            String detail = response.body() == null ? "" : response.body();
            throw new IllegalStateException("analytics rechazó el mart " + mart + ": HTTP " + response.statusCode()
                    + (detail.isBlank() ? "" : " " + detail.substring(0, Math.min(detail.length(), 300))));
        }
    }

    /** Mismo formato que JwtTokenService de libs/common: subject = usuario y claim "role". */
    private String serviceToken() {
        Instant now = clock.instant();
        return Jwts.builder()
                .subject(SERVICE_USER)
                .claim("role", "ADMIN")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(TOKEN_TTL)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }
}
