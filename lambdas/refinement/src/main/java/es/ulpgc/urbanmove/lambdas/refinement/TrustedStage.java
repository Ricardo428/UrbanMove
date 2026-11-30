package es.ulpgc.urbanmove.lambdas.refinement;

import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.EventType;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Capa trusted: lee la raw de cada día, valida los eventos, quita los duplicados y deja un fichero por tipo y día
 * con los eventos ordenados por fecha. Reconstruye el día entero cada vez (raw es inmutable), así que ejecutarlo dos
 * veces deja lo mismo y un evento que llegó tarde a raw entra en la siguiente ejecución.
 */
final class TrustedStage {

    /** Los rechazados de ese día van aparte, con su motivo, para poder revisarlos. */
    record Result(int accepted, int duplicates, int rejected) {

        Result plus(Result other) {
            return new Result(accepted + other.accepted, duplicates + other.duplicates, rejected + other.rejected);
        }
    }

    private static final Comparator<EventEnvelope> BY_TIME_THEN_ID =
            Comparator.comparing(EventEnvelope::timestamp).thenComparing(event -> event.eventId().toString());

    private final LakeStore store;

    TrustedStage(LakeStore store) {
        this.store = store;
    }

    Result run(List<LocalDate> days, Consumer<String> log) {
        Result total = new Result(0, 0, 0);
        for (LocalDate day : days) {
            Result result = refineDay(day);
            log.accept("trusted " + day + ": aceptados=" + result.accepted() + ", duplicados=" + result.duplicates()
                    + ", rechazados=" + result.rejected());
            total = total.plus(result);
        }
        return total;
    }

    private Result refineDay(LocalDate day) {
        Map<EventType, Map<UUID, EventEnvelope>> accepted = new EnumMap<>(EventType.class);
        List<String> rejections = new ArrayList<>();
        int duplicates = 0;
        for (String key : store.list(LakeKeys.rawDay(day))) {
            EventValidator.Verdict verdict = EventValidator.validate(store.read(key), day);
            if (!verdict.accepted()) {
                rejections.add(rejection(key, verdict.rejection()));
                continue;
            }
            Map<UUID, EventEnvelope> ofType = accepted.computeIfAbsent(verdict.type(), t -> new LinkedHashMap<>());
            if (ofType.putIfAbsent(verdict.event().eventId(), verdict.event()) != null) {
                duplicates++;
            }
        }
        int acceptedCount = 0;
        for (Map.Entry<EventType, Map<UUID, EventEnvelope>> entry : accepted.entrySet()) {
            List<EventEnvelope> events = entry.getValue().values().stream().sorted(BY_TIME_THEN_ID).toList();
            store.write(LakeKeys.trustedFile(entry.getKey(), day), events.stream().map(EventJson::write)
                    .collect(Collectors.joining("\n", "", "\n")));
            acceptedCount += events.size();
        }
        String quarantineKey = LakeKeys.quarantineFile(day);
        if (rejections.isEmpty()) {
            store.delete(quarantineKey);
        } else {
            store.write(quarantineKey, String.join("\n", rejections) + "\n");
        }
        return new Result(acceptedCount, duplicates, rejections.size());
    }

    /** Una línea JSON por rechazo: el motivo y la clave raw de donde sale (el contenido se lee allí). */
    private static String rejection(String rawKey, String reason) {
        ObjectNode node = EventJson.mapper().createObjectNode();
        node.put("reason", reason);
        node.put("rawKey", rawKey);
        return node.toString();
    }
}
