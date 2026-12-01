package es.ulpgc.urbanmove.lambdas.refinement;

import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.EventPayload;
import es.ulpgc.urbanmove.events.EventType;
import es.ulpgc.urbanmove.events.MaintenanceReason;
import es.ulpgc.urbanmove.events.VehicleType;
import es.ulpgc.urbanmove.events.payload.DemandHotspotDetected;
import es.ulpgc.urbanmove.events.payload.RelocationOrderCompleted;
import es.ulpgc.urbanmove.events.payload.RelocationOrderCreated;
import es.ulpgc.urbanmove.events.payload.ReservationCancelled;
import es.ulpgc.urbanmove.events.payload.ReservationExpired;
import es.ulpgc.urbanmove.events.payload.RideFinished;
import es.ulpgc.urbanmove.events.payload.RideStarted;
import es.ulpgc.urbanmove.events.payload.VehicleBatteryLow;
import es.ulpgc.urbanmove.events.payload.VehicleReserved;
import es.ulpgc.urbanmove.events.payload.VehicleReturnedToService;
import es.ulpgc.urbanmove.events.payload.VehicleWithdrawnForMaintenance;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Eventos de prueba y su colocación en la capa raw, como la dejaría la Lambda de ingesta. */
final class TestEvents {

    private TestEvents() {
    }

    static EventEnvelope envelope(UUID id, Instant at, String source, EventPayload payload) {
        EventType type = EventType.of(payload.getClass());
        return new EventEnvelope(id, at, source, type.wireName(), type.version(), "c-test",
                EventJson.mapper().valueToTree(payload));
    }

    static EventEnvelope reserved(String reservationId, String zoneId, VehicleType type, Instant at) {
        return envelope(UUID.randomUUID(), at, "reservations",
                new VehicleReserved(reservationId, "v-1", type, "u-1", zoneId, at.plusSeconds(600)));
    }

    static EventEnvelope started(String rideId, String reservationId, String zoneId, VehicleType type, Instant at) {
        return envelope(UUID.randomUUID(), at, "rides",
                new RideStarted(rideId, "v-1", type, "u-1", reservationId, zoneId, at));
    }

    static EventEnvelope finished(String rideId, String originZoneId, String destinationZoneId, Instant at,
            int durationMinutes, String cost) {
        return envelope(UUID.randomUUID(), at, "rides", new RideFinished(rideId, "v-1", "u-1", originZoneId,
                destinationZoneId, at, durationMinutes, new BigDecimal(cost), 80));
    }

    static EventEnvelope cancelled(String reservationId, Instant at) {
        return envelope(UUID.randomUUID(), at, "reservations", new ReservationCancelled(reservationId, "v-1", "u-1", at));
    }

    static EventEnvelope expired(String reservationId, Instant at) {
        return envelope(UUID.randomUUID(), at, "reservations", new ReservationExpired(reservationId, "v-1", "u-1", at));
    }

    static EventEnvelope batteryLow(MaintenanceReason reason, Instant at) {
        return envelope(UUID.randomUUID(), at, "maintenance", new VehicleBatteryLow("v-1", reason, 12, at));
    }

    static EventEnvelope withdrawn(String orderId, MaintenanceReason reason, Instant at) {
        return envelope(UUID.randomUUID(), at, "maintenance",
                new VehicleWithdrawnForMaintenance("v-1", orderId, reason, at));
    }

    static EventEnvelope returned(String orderId, Instant at) {
        return envelope(UUID.randomUUID(), at, "maintenance", new VehicleReturnedToService("v-1", orderId, "centro", at));
    }

    static EventEnvelope hotspot(String zoneId, VehicleType type, Instant at) {
        return envelope(UUID.randomUUID(), at, "lambda-relocation",
                new DemandHotspotDetected(zoneId, type, 2, 14, at.minusSeconds(3600), at));
    }

    static EventEnvelope orderCreated(String orderId, String toZoneId, VehicleType type, Instant at) {
        return envelope(UUID.randomUUID(), at, "relocation-orders",
                new RelocationOrderCreated(orderId, "norte", toZoneId, type, 4, at));
    }

    static EventEnvelope orderCompleted(String orderId, String toZoneId, Instant at) {
        return envelope(UUID.randomUUID(), at, "relocation-orders",
                new RelocationOrderCompleted(orderId, List.of("v-1", "v-2"), toZoneId, at));
    }

    /** Guarda el evento en raw, en la clave que le toca por su fecha (ADR-010). */
    static String putRaw(InMemoryLakeStore store, EventEnvelope event) {
        return putRaw(store, event, EventJson.write(event));
    }

    static String putRaw(InMemoryLakeStore store, EventEnvelope event, String json) {
        String day = event.timestamp().toString().substring(0, 10);
        String key = "raw/event_date=" + day + "/event_type=" + event.type() + "/source=" + event.source() + "/"
                + event.eventId() + ".json";
        store.write(key, json);
        return key;
    }
}
