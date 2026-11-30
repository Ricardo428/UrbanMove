package es.ulpgc.urbanmove.lambdas.refinement;

import com.fasterxml.jackson.databind.node.ObjectNode;
import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.EventType;
import es.ulpgc.urbanmove.events.payload.RideStarted;
import es.ulpgc.urbanmove.events.payload.VehicleReserved;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Peticiones de recurso, la materia prima del mart de demanda: cada VehicleReserved y cada RideStarted sin reserva
 * previa. Un viaje que viene de una reserva no cuenta otra vez: ya contó cuando se reservó. No lleva el usuario, que
 * el mart de demanda no necesita.
 */
final class DemandDomain implements CuratedDomain {

    static final String UNKNOWN_TYPE = "UNKNOWN";

    @Override
    public String name() {
        return "demand";
    }

    @Override
    public String fileName() {
        return "requests.jsonl";
    }

    @Override
    public Set<EventType> reads() {
        return Set.of(EventType.VEHICLE_RESERVED, EventType.RIDE_STARTED);
    }

    @Override
    public List<Fact> build(TrustedView view) {
        List<Request> requests = new ArrayList<>();
        for (EventEnvelope event : view.events(EventType.VEHICLE_RESERVED)) {
            VehicleReserved reserved = event.payloadAs(VehicleReserved.class);
            requests.add(new Request(reserved.reservationId(), "RESERVATION", reserved.zoneId(),
                    typeName(reserved.vehicleType()), event));
        }
        for (EventEnvelope event : view.events(EventType.RIDE_STARTED)) {
            RideStarted started = event.payloadAs(RideStarted.class);
            if (started.reservationId() == null) {
                requests.add(new Request(started.rideId(), "RIDE", started.originZoneId(),
                        typeName(started.vehicleType()), event));
            }
        }
        requests.sort(Comparator.comparing((Request request) -> request.event().timestamp())
                .thenComparing(Request::requestId));
        return requests.stream().map(DemandDomain::toFact).toList();
    }

    private static Fact toFact(Request request) {
        ObjectNode node = EventJson.mapper().createObjectNode();
        node.put("requestId", request.requestId());
        node.put("kind", request.kind());
        node.put("zoneId", request.zoneId());
        node.put("vehicleType", request.vehicleType());
        node.put("at", request.event().timestamp().toString());
        return new Fact(request.event().timestamp().atZone(ZoneOffset.UTC).toLocalDate(), node.toString());
    }

    private static String typeName(Enum<?> vehicleType) {
        return vehicleType == null ? UNKNOWN_TYPE : vehicleType.name();
    }

    private record Request(String requestId, String kind, String zoneId, String vehicleType, EventEnvelope event) {
    }
}
