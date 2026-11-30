package es.ulpgc.urbanmove.lambdas.refinement;

import com.fasterxml.jackson.databind.node.ObjectNode;
import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.EventType;
import es.ulpgc.urbanmove.events.payload.RideFinished;
import es.ulpgc.urbanmove.events.payload.RideStarted;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Viajes terminados, la materia prima del mart de viajes: una fila por RideFinished, con el tipo de vehículo que trae
 * el RideStarted del mismo viaje (RideFinished no lo lleva). Sin su RideStarted, o con uno anterior a que el evento
 * llevara el tipo, queda como UNKNOWN. No lleva el usuario ni el vehículo, que el mart no necesita.
 *
 * El coste va como texto para no pasar por un número decimal de coma flotante: las sumas del mart son exactas.
 */
final class RidesDomain implements CuratedDomain {

    @Override
    public String name() {
        return "rides";
    }

    @Override
    public String fileName() {
        return "finished.jsonl";
    }

    @Override
    public Set<EventType> reads() {
        return Set.of(EventType.RIDE_STARTED, EventType.RIDE_FINISHED);
    }

    @Override
    public List<Fact> build(TrustedView view) {
        Map<String, String> typeByRide = new HashMap<>();
        for (EventEnvelope event : view.events(EventType.RIDE_STARTED)) {
            RideStarted started = event.payloadAs(RideStarted.class);
            typeByRide.putIfAbsent(started.rideId(), DemandDomain.typeName(started.vehicleType()));
        }
        // Dos eventos distintos del mismo viaje (un reenvío con otro eventId) cuentan como un solo viaje: el primero.
        Map<String, RideFinished> finishedByRide = new LinkedHashMap<>();
        for (EventEnvelope event : view.events(EventType.RIDE_FINISHED)) {
            RideFinished finished = event.payloadAs(RideFinished.class);
            finishedByRide.putIfAbsent(finished.rideId(), finished);
        }
        return finishedByRide.values().stream()
                .sorted(Comparator.comparing(RideFinished::endTime).thenComparing(RideFinished::rideId))
                .map(finished -> toFact(finished, typeByRide.getOrDefault(finished.rideId(), DemandDomain.UNKNOWN_TYPE)))
                .toList();
    }

    private static Fact toFact(RideFinished finished, String vehicleType) {
        ObjectNode node = EventJson.mapper().createObjectNode();
        node.put("rideId", finished.rideId());
        node.put("originZoneId", finished.originZoneId());
        node.put("destinationZoneId", finished.destinationZoneId());
        node.put("vehicleType", vehicleType);
        node.put("endTime", finished.endTime().toString());
        node.put("durationMinutes", finished.durationMinutes());
        node.put("cost", finished.preliminaryCost().toPlainString());
        return new Fact(finished.endTime().atZone(ZoneOffset.UTC).toLocalDate(), node.toString());
    }
}
