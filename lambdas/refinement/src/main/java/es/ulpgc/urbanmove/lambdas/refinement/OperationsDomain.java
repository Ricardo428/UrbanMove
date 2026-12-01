package es.ulpgc.urbanmove.lambdas.refinement;

import com.fasterxml.jackson.databind.node.ObjectNode;
import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.EventType;
import es.ulpgc.urbanmove.events.payload.DemandHotspotDetected;
import es.ulpgc.urbanmove.events.payload.RelocationOrderCompleted;
import es.ulpgc.urbanmove.events.payload.RelocationOrderCreated;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Hechos de recolocación, la materia prima del mart de operaciones. Una fila por cada zona con demanda no atendida
 * detectada (HOTSPOT, en el día de su evento), por cada orden creada (CREATED, el día de createdAt) y por cada orden
 * completada (COMPLETED, el día de completedAt). La zona es la de destino de la orden o la del hotspot.
 *
 * RelocationOrderCompleted no lleva el tipo de recurso ni cuándo se creó la orden: se toman de la creación de la misma
 * orden (orderId), que puede ser de días atrás (de ahí contextDays). Si esa creación no aparece, la finalización sale
 * con tipo UNKNOWN y sin retraso, y el mart la cuenta pero no la usa para el retraso medio. Sin ids de orden ni de
 * recursos en las filas: el mart no los necesita.
 */
final class OperationsDomain implements CuratedDomain {

    /** Una orden de recolocación se completa, con holgura, en una semana. */
    static final int CONTEXT_DAYS = 7;

    @Override
    public String name() {
        return "operations";
    }

    @Override
    public String fileName() {
        return "events.jsonl";
    }

    @Override
    public Set<EventType> reads() {
        return Set.of(EventType.DEMAND_HOTSPOT_DETECTED, EventType.RELOCATION_ORDER_CREATED,
                EventType.RELOCATION_ORDER_COMPLETED);
    }

    @Override
    public int contextDays() {
        return CONTEXT_DAYS;
    }

    @Override
    public List<Fact> build(TrustedView view) {
        // Dos eventos distintos de la misma orden (un reenvío con otro eventId) cuentan como uno: el primero.
        Map<String, RelocationOrderCreated> created = new LinkedHashMap<>();
        for (EventEnvelope event : view.events(EventType.RELOCATION_ORDER_CREATED)) {
            RelocationOrderCreated order = event.payloadAs(RelocationOrderCreated.class);
            created.putIfAbsent(order.orderId(), order);
        }
        Map<String, RelocationOrderCompleted> completed = new LinkedHashMap<>();
        for (EventEnvelope event : view.events(EventType.RELOCATION_ORDER_COMPLETED)) {
            RelocationOrderCompleted order = event.payloadAs(RelocationOrderCompleted.class);
            completed.putIfAbsent(order.orderId(), order);
        }

        List<Entry> entries = new ArrayList<>();
        for (EventEnvelope event : view.events(EventType.DEMAND_HOTSPOT_DETECTED)) {
            DemandHotspotDetected hotspot = event.payloadAs(DemandHotspotDetected.class);
            entries.add(new Entry(event.timestamp(), "HOTSPOT", event.eventId().toString(), hotspot.zoneId(),
                    DemandDomain.typeName(hotspot.vehicleType()), null));
        }
        for (RelocationOrderCreated order : created.values()) {
            entries.add(new Entry(order.createdAt(), "CREATED", order.orderId(), order.toZoneId(),
                    DemandDomain.typeName(order.vehicleType()), null));
        }
        for (RelocationOrderCompleted order : completed.values()) {
            RelocationOrderCreated origin = created.get(order.orderId());
            String type = origin == null ? DemandDomain.UNKNOWN_TYPE : DemandDomain.typeName(origin.vehicleType());
            Long minutes = null;
            if (origin != null && !order.completedAt().isBefore(origin.createdAt())) {
                minutes = Duration.between(origin.createdAt(), order.completedAt()).toMinutes();
            }
            entries.add(new Entry(order.completedAt(), "COMPLETED", order.orderId(), order.toZoneId(), type, minutes));
        }
        entries.sort(Comparator.comparing(Entry::at).thenComparing(Entry::kind).thenComparing(Entry::id));
        return entries.stream().map(OperationsDomain::toFact).toList();
    }

    private static Fact toFact(Entry entry) {
        ObjectNode node = EventJson.mapper().createObjectNode();
        node.put("kind", entry.kind());
        node.put("zoneId", entry.zoneId());
        node.put("vehicleType", entry.vehicleType());
        node.put("at", entry.at().toString());
        if (entry.delayMinutes() != null) {
            node.put("delayMinutes", entry.delayMinutes());
        }
        return new Fact(entry.at().atZone(ZoneOffset.UTC).toLocalDate(), node.toString());
    }

    /** {@code id} solo sirve para ordenar de forma estable; no se escribe. */
    private record Entry(Instant at, String kind, String id, String zoneId, String vehicleType, Long delayMinutes) {
    }
}
