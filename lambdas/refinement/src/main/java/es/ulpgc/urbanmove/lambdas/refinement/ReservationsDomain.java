package es.ulpgc.urbanmove.lambdas.refinement;

import com.fasterxml.jackson.databind.node.ObjectNode;
import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.EventType;
import es.ulpgc.urbanmove.events.payload.ReservationCancelled;
import es.ulpgc.urbanmove.events.payload.ReservationExpired;
import es.ulpgc.urbanmove.events.payload.RideStarted;
import es.ulpgc.urbanmove.events.payload.VehicleReserved;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reservas con su desenlace, la materia prima del mart de reservas: una fila por VehicleReserved, que dice cómo
 * terminó (USED si un viaje la usó, CANCELLED, EXPIRED) o PENDING si todavía no hay nada. El día de la fila es el de
 * creación. Si el desenlace llega a raw más tarde, la siguiente ejecución recalcula la fila y deja de ser PENDING.
 *
 * Una reserva solo puede acabar de una manera; si por un error hubiera dos eventos, cuenta el primero y, a la misma
 * hora, USED antes que CANCELLED y CANCELLED antes que EXPIRED. No lleva el usuario ni el vehículo.
 */
final class ReservationsDomain implements CuratedDomain {

    static final String PENDING = "PENDING";

    @Override
    public String name() {
        return "reservations";
    }

    @Override
    public String fileName() {
        return "reservations.jsonl";
    }

    @Override
    public Set<EventType> reads() {
        return Set.of(EventType.VEHICLE_RESERVED, EventType.RIDE_STARTED, EventType.RESERVATION_CANCELLED,
                EventType.RESERVATION_EXPIRED);
    }

    @Override
    public List<Fact> build(TrustedView view) {
        Map<String, Resolution> resolutions = new HashMap<>();
        for (EventEnvelope event : view.events(EventType.RIDE_STARTED)) {
            RideStarted started = event.payloadAs(RideStarted.class);
            if (started.reservationId() != null) {
                resolve(resolutions, started.reservationId(), new Resolution("USED", 0, started.startTime()));
            }
        }
        for (EventEnvelope event : view.events(EventType.RESERVATION_CANCELLED)) {
            ReservationCancelled cancelled = event.payloadAs(ReservationCancelled.class);
            resolve(resolutions, cancelled.reservationId(), new Resolution("CANCELLED", 1, cancelled.cancelledAt()));
        }
        for (EventEnvelope event : view.events(EventType.RESERVATION_EXPIRED)) {
            ReservationExpired expired = event.payloadAs(ReservationExpired.class);
            resolve(resolutions, expired.reservationId(), new Resolution("EXPIRED", 2, expired.expiredAt()));
        }

        // Dos eventos distintos de la misma reserva (un reenvío con otro eventId) cuentan como una: el primero.
        Map<String, EventEnvelope> created = new LinkedHashMap<>();
        for (EventEnvelope event : view.events(EventType.VEHICLE_RESERVED)) {
            created.putIfAbsent(event.payloadAs(VehicleReserved.class).reservationId(), event);
        }
        return created.values().stream()
                .sorted(Comparator.comparing(EventEnvelope::timestamp)
                        .thenComparing(event -> event.payloadAs(VehicleReserved.class).reservationId()))
                .map(event -> toFact(event, resolutions.get(event.payloadAs(VehicleReserved.class).reservationId())))
                .toList();
    }

    private static void resolve(Map<String, Resolution> resolutions, String reservationId, Resolution candidate) {
        resolutions.merge(reservationId, candidate, (current, other) -> other.isBefore(current) ? other : current);
    }

    private static Fact toFact(EventEnvelope event, Resolution resolution) {
        VehicleReserved reserved = event.payloadAs(VehicleReserved.class);
        ObjectNode node = EventJson.mapper().createObjectNode();
        node.put("reservationId", reserved.reservationId());
        node.put("zoneId", reserved.zoneId());
        node.put("vehicleType", DemandDomain.typeName(reserved.vehicleType()));
        node.put("createdAt", event.timestamp().toString());
        node.put("outcome", resolution == null ? PENDING : resolution.outcome());
        if (resolution != null) {
            node.put("resolvedAt", resolution.at().toString());
        }
        return new Fact(event.timestamp().atZone(ZoneOffset.UTC).toLocalDate(), node.toString());
    }

    private record Resolution(String outcome, int priority, Instant at) {

        boolean isBefore(Resolution other) {
            int byTime = at.compareTo(other.at);
            return byTime != 0 ? byTime < 0 : priority < other.priority;
        }
    }
}
