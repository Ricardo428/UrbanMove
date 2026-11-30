package es.ulpgc.urbanmove.lambdas.refinement;

import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.EventType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Los eventos de trusted de unos días y unos tipos, ya leídos, para que los dominios de curated los junten. */
final class TrustedView {

    private final Map<EventType, List<EventEnvelope>> byType;

    private TrustedView(Map<EventType, List<EventEnvelope>> byType) {
        this.byType = byType;
    }

    static TrustedView load(LakeStore store, Collection<LocalDate> days, Set<EventType> types) {
        Map<EventType, List<EventEnvelope>> byType = new EnumMap<>(EventType.class);
        for (EventType type : types) {
            List<EventEnvelope> events = new java.util.ArrayList<>();
            for (LocalDate day : days) {
                for (String key : store.list(LakeKeys.trustedPartition(type, day))) {
                    for (String line : store.read(key).split("\n")) {
                        if (!line.isBlank()) {
                            events.add(EventJson.read(line));
                        }
                    }
                }
            }
            events.sort(Comparator.comparing(EventEnvelope::timestamp)
                    .thenComparing(event -> event.eventId().toString()));
            byType.put(type, events);
        }
        return new TrustedView(byType);
    }

    /** Los eventos de ese tipo, por fecha y luego por eventId. Vacío si el dominio no lo pidió o no hay ninguno. */
    List<EventEnvelope> events(EventType type) {
        return byType.getOrDefault(type, List.of());
    }
}
