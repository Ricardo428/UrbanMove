package es.ulpgc.urbanmove.events.payload;

import es.ulpgc.urbanmove.events.EventPayload;
import es.ulpgc.urbanmove.events.VehicleType;
import java.time.Instant;

/**
 * Zona y tipo de recurso con más peticiones que un umbral y menos disponibles que otro, en la ventana indicada.
 * Lo publica la Lambda de recolocación.
 */
public record DemandHotspotDetected(
        String zoneId,
        VehicleType vehicleType,
        int availableCount,
        int requestsLastHour,
        Instant windowStart,
        Instant windowEnd) implements EventPayload {
}
