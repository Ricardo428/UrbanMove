package es.ulpgc.urbanmove.events.payload;

import es.ulpgc.urbanmove.events.EventPayload;
import es.ulpgc.urbanmove.events.VehicleType;
import java.time.Instant;

/** Orden para llevar recursos de un tipo a la zona del hotspot, desde la otra zona con más disponibles. */
public record RelocationOrderCreated(
        String orderId,
        String fromZoneId,
        String toZoneId,
        VehicleType vehicleType,
        int quantity,
        Instant createdAt) implements EventPayload {
}
