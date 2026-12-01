package es.ulpgc.urbanmove.analytics.overview;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import es.ulpgc.urbanmove.common.security.JwtTokenService;
import es.ulpgc.urbanmove.common.security.Role;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Llamadas GET a los demás servicios para la instantánea y la salud. Se autentican con un token de servicio con rol
 * ADMIN que firma Analytics con el secreto JWT compartido (ADR-006), y cada una tiene un timeout total (conexión,
 * respuesta y cuerpo): un servicio lento o caído no cuelga la consulta del dashboard.
 *
 * Las llamadas son asíncronas y no fallan nunca: el futuro devuelto siempre se completa, con el JSON de la respuesta
 * si el servicio contesta 2xx con un JSON, o vacío si no responde a tiempo, responde con otro código o con algo que no
 * es JSON. Quien llama decide qué significa "vacío" (bloque null, servicio DOWN).
 */
@Component
public class OwnerHttp {

    static final String SERVICE_ID = "svc-analytics";

    private static final Logger log = LoggerFactory.getLogger(OwnerHttp.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AnalyticsProperties properties;
    private final Supplier<String> token;
    private final HttpClient client;

    @Autowired
    public OwnerHttp(AnalyticsProperties properties, JwtTokenService tokens) {
        this(properties, () -> tokens.generate(SERVICE_ID, Role.ADMIN));
    }

    OwnerHttp(AnalyticsProperties properties, Supplier<String> token) {
        this.properties = properties;
        this.token = token;
        this.client = HttpClient.newBuilder().connectTimeout(properties.timeout()).build();
    }

    public CompletableFuture<Optional<JsonNode>> getJson(String service, String path) {
        String base = properties.urlOf(service);
        if (base == null) {
            log.error("El servicio {} no está en urbanmove.analytics.services", service);
            return CompletableFuture.completedFuture(Optional.empty());
        }
        Duration timeout = properties.timeout();
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + path))
                    .timeout(timeout)
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + token.get())
                    .GET()
                    .build();
            return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .orTimeout(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)
                    .handle((response, error) -> {
                        if (error != null) {
                            log.warn("{} no responde en {}: {}", service, path, describe(error));
                            return Optional.<JsonNode>empty();
                        }
                        return parse(service, path, response);
                    });
        } catch (IllegalArgumentException e) {
            log.error("Dirección no válida para {}: {}", service, base + path);
            return CompletableFuture.completedFuture(Optional.empty());
        }
    }

    private static Optional<JsonNode> parse(String service, String path, HttpResponse<String> response) {
        if (response.statusCode() / 100 != 2) {
            log.warn("{} respondió {} en {}", service, response.statusCode(), path);
            return Optional.empty();
        }
        try {
            JsonNode body = JSON.readTree(response.body());
            return body == null || body.isMissingNode() ? Optional.empty() : Optional.of(body);
        } catch (java.io.IOException e) {
            log.warn("{} respondió algo que no es JSON en {}", service, path);
            return Optional.empty();
        }
    }

    private static String describe(Throwable error) {
        Throwable cause = error.getCause() != null && error instanceof java.util.concurrent.CompletionException
                ? error.getCause() : error;
        return cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : " " + cause.getMessage());
    }
}
