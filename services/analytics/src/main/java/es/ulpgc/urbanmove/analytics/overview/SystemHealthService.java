package es.ulpgc.urbanmove.analytics.overview;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Qué servicios responden y cuántos mensajes hay en cada dead-letter queue. Un servicio está UP si su
 * /actuator/health responde 2xx con "status": "UP"; en cualquier otro caso (no responde, 503, otro estado), DOWN.
 * Todo se pide a la vez, con el timeout de la configuración.
 */
@Service
public class SystemHealthService {

    private static final Logger log = LoggerFactory.getLogger(SystemHealthService.class);

    private final OwnerHttp http;
    private final AnalyticsProperties properties;
    private final DeadLetterQueues deadLetterQueues;
    private final Clock clock;

    public SystemHealthService(OwnerHttp http, AnalyticsProperties properties, DeadLetterQueues deadLetterQueues,
            Clock clock) {
        this.http = http;
        this.properties = properties;
        this.deadLetterQueues = deadLetterQueues;
        this.clock = clock;
    }

    public SystemHealth systemHealth() {
        Map<String, Integer> watched = properties.services() == null ? Map.of() : properties.services();
        CompletableFuture<Optional<List<QueueDepth>>> queues = CompletableFuture
                .supplyAsync(this::readQueues)
                .orTimeout(properties.timeout().toMillis(), TimeUnit.MILLISECONDS)
                .exceptionally(error -> {
                    log.warn("No se han podido leer las dead-letter queues a tiempo: {}", error.toString());
                    return Optional.empty();
                });
        List<String> names = new ArrayList<>(watched.keySet());
        List<CompletableFuture<Optional<JsonNode>>> health = names.stream()
                .map(name -> http.getJson(name, "/actuator/health")).toList();
        CompletableFuture.allOf(health.toArray(new CompletableFuture<?>[0])).join();
        queues.join();

        List<SystemHealth.ServiceStatus> services = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            boolean up = health.get(i).join().map(body -> "UP".equals(body.path("status").asText())).orElse(false);
            services.add(new SystemHealth.ServiceStatus(names.get(i), up ? "UP" : "DOWN"));
        }
        List<QueueDepth> depths = queues.join().orElse(null);
        Integer failed = depths == null ? null : depths.stream().mapToInt(QueueDepth::messages).sum();
        return new SystemHealth(clock.instant(), services, depths, failed);
    }

    private Optional<List<QueueDepth>> readQueues() {
        try {
            return Optional.of(deadLetterQueues.depths());
        } catch (DeadLetterQueues.DeadLetterQueuesUnavailableException e) {
            log.warn(e.getMessage());
            return Optional.empty();
        }
    }
}
