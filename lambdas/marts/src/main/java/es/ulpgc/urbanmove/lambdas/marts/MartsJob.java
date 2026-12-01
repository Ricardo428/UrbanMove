package es.ulpgc.urbanmove.lambdas.marts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Lógica de la Lambda de marts, sin nada de AWS para poder probarla con un almacén en memoria y un servidor HTTP
 * local. Para cada mart lee curated, agrega la ventana reciente y se la manda a Analytics, que la sustituye en una
 * transacción (ADR-013). Repetirla da el mismo resultado.
 *
 * El {@code dataUpTo} que acompaña a cada ventana es la marca que dejó el refinado: hasta dónde había leído el lago.
 * Si el refinado se para, la marca no avanza y Analytics lo cuenta, aunque esta Lambda siga funcionando.
 */
final class MartsJob {

    record Result(List<String> written, List<String> failed, boolean waitingForRefinement) {

        String summary() {
            if (waitingForRefinement) {
                return "el refinado todavía no ha dejado su marca: nada que escribir";
            }
            return "marts escritos=" + written + ", con error=" + failed.size();
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final LakeReader lake;
    private final AnalyticsClient analytics;
    private final List<Mart> marts;
    private final Clock clock;
    private final int lookbackDays;

    MartsJob(LakeReader lake, AnalyticsClient analytics, List<Mart> marts, Clock clock, int lookbackDays) {
        this.lake = lake;
        this.analytics = analytics;
        this.marts = marts;
        this.clock = clock;
        this.lookbackDays = lookbackDays;
    }

    /** Los marts que hay hoy. Cada mart nuevo añade el suyo aquí. */
    static List<Mart> defaultMarts() {
        return List.of(new DemandMart(), new RidesMart(), new ReservationsMart(), new MaintenanceMart(),
                new OperationsMart());
    }

    Result run(Consumer<String> log) {
        String correlationId = "lambda-marts-" + UUID.randomUUID();
        Instant dataUpTo = readWatermark();
        if (dataUpTo == null) {
            Result waiting = new Result(List.of(), List.of(), true);
            log.accept("[" + correlationId + "] " + waiting.summary());
            return waiting;
        }
        Instant now = clock.instant();
        List<String> written = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        // Un mart que falla no impide escribir los demás: la ejecución falla al final, con todos los errores.
        for (Mart mart : marts) {
            try {
                MartPayload payload = mart.build(lake, now, lookbackDays);
                analytics.putWindow(mart.name(), body(payload, dataUpTo), correlationId);
                written.add(mart.name());
                log.accept("[" + correlationId + "] " + mart.name() + ": " + payload.rows().size() + " filas, ventana "
                        + payload.windowFrom() + " a " + payload.windowTo() + ", datos hasta " + dataUpTo
                        + (payload.ignored() > 0 ? ", hechos fuera de la ventana: " + payload.ignored() : ""));
            } catch (RuntimeException e) {
                failed.add(mart.name() + " (" + e.getMessage() + ")");
                log.accept("[" + correlationId + "] " + mart.name() + " ha fallado: " + e.getMessage());
            }
        }
        return new Result(List.copyOf(written), List.copyOf(failed), false);
    }

    private static ObjectNode body(MartPayload payload, Instant dataUpTo) {
        ObjectNode body = JSON.createObjectNode();
        body.put("windowFrom", payload.windowFrom().toString());
        body.put("windowTo", payload.windowTo().toString());
        body.put("dataUpTo", dataUpTo.toString());
        ArrayNode rows = body.putArray("rows");
        payload.rows().forEach(rows::add);
        return body;
    }

    /** null si el refinado aún no ha corrido nunca; una marca ilegible es un error, no un "todavía". */
    private Instant readWatermark() {
        String key = LakeKeys.refinementWatermark();
        if (!lake.list(key).contains(key)) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(lake.read(key));
            return Instant.parse(node.path("refinedUpTo").asText());
        } catch (IOException | DateTimeParseException e) {
            throw new IllegalStateException("La marca del refinado (" + key + ") no se puede leer: " + e.getMessage(), e);
        }
    }
}
