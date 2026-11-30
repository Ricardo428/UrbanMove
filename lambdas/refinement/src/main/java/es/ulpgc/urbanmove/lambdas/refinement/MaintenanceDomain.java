package es.ulpgc.urbanmove.lambdas.refinement;

import com.fasterxml.jackson.databind.node.ObjectNode;
import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.EventType;
import es.ulpgc.urbanmove.events.payload.VehicleBatteryLow;
import es.ulpgc.urbanmove.events.payload.VehicleReturnedToService;
import es.ulpgc.urbanmove.events.payload.VehicleWithdrawnForMaintenance;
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
 * Hechos de mantenimiento, la materia prima del mart de mantenimiento. Una fila por cada detección (DETECTED), por
 * cada retirada (WITHDRAWN) y por cada reincorporación (RETURNED), cada una en el día de su evento.
 *
 * VehicleReturnedToService no lleva el motivo ni cuándo se retiró el recurso: se toman de la retirada de la misma
 * orden (orderId), que puede ser de días atrás (de ahí contextDays). Si esa retirada no aparece, la reincorporación
 * sale con motivo UNKNOWN y sin duración, y el mart la cuenta pero no la usa para el tiempo medio fuera de servicio.
 * Sin vehículo ni orden en las filas: el mart no los necesita.
 */
final class MaintenanceDomain implements CuratedDomain {

    static final String UNKNOWN_REASON = "UNKNOWN";
    /** Una orden de mantenimiento se cierra, con holgura, en una semana. */
    static final int CONTEXT_DAYS = 7;

    @Override
    public String name() {
        return "maintenance";
    }

    @Override
    public String fileName() {
        return "events.jsonl";
    }

    @Override
    public Set<EventType> reads() {
        return Set.of(EventType.VEHICLE_BATTERY_LOW, EventType.VEHICLE_WITHDRAWN_FOR_MAINTENANCE,
                EventType.VEHICLE_RETURNED_TO_SERVICE);
    }

    @Override
    public int contextDays() {
        return CONTEXT_DAYS;
    }

    @Override
    public List<Fact> build(TrustedView view) {
        // Dos eventos distintos de la misma orden (un reenvío con otro eventId) cuentan como uno: el primero.
        Map<String, VehicleWithdrawnForMaintenance> withdrawals = new LinkedHashMap<>();
        for (EventEnvelope event : view.events(EventType.VEHICLE_WITHDRAWN_FOR_MAINTENANCE)) {
            VehicleWithdrawnForMaintenance withdrawn = event.payloadAs(VehicleWithdrawnForMaintenance.class);
            withdrawals.putIfAbsent(withdrawn.orderId(), withdrawn);
        }
        Map<String, VehicleReturnedToService> returns = new LinkedHashMap<>();
        for (EventEnvelope event : view.events(EventType.VEHICLE_RETURNED_TO_SERVICE)) {
            VehicleReturnedToService returned = event.payloadAs(VehicleReturnedToService.class);
            returns.putIfAbsent(returned.orderId(), returned);
        }

        List<Entry> entries = new ArrayList<>();
        for (EventEnvelope event : view.events(EventType.VEHICLE_BATTERY_LOW)) {
            VehicleBatteryLow detected = event.payloadAs(VehicleBatteryLow.class);
            entries.add(new Entry(detected.detectedAt(), "DETECTED", event.eventId().toString(),
                    detected.reason().name(), null));
        }
        for (VehicleWithdrawnForMaintenance withdrawn : withdrawals.values()) {
            entries.add(new Entry(withdrawn.withdrawnAt(), "WITHDRAWN", withdrawn.orderId(), withdrawn.reason().name(),
                    null));
        }
        for (VehicleReturnedToService returned : returns.values()) {
            VehicleWithdrawnForMaintenance withdrawal = withdrawals.get(returned.orderId());
            String reason = withdrawal == null ? UNKNOWN_REASON : withdrawal.reason().name();
            Long minutes = null;
            if (withdrawal != null && !returned.returnedAt().isBefore(withdrawal.withdrawnAt())) {
                minutes = Duration.between(withdrawal.withdrawnAt(), returned.returnedAt()).toMinutes();
            }
            entries.add(new Entry(returned.returnedAt(), "RETURNED", returned.orderId(), reason, minutes));
        }
        entries.sort(Comparator.comparing(Entry::at).thenComparing(Entry::kind).thenComparing(Entry::id));
        return entries.stream().map(MaintenanceDomain::toFact).toList();
    }

    private static Fact toFact(Entry entry) {
        ObjectNode node = EventJson.mapper().createObjectNode();
        node.put("kind", entry.kind());
        node.put("reason", entry.reason());
        node.put("at", entry.at().toString());
        if (entry.outOfServiceMinutes() != null) {
            node.put("outOfServiceMinutes", entry.outOfServiceMinutes());
        }
        return new Fact(entry.at().atZone(ZoneOffset.UTC).toLocalDate(), node.toString());
    }

    /** {@code id} solo sirve para ordenar de forma estable; no se escribe. */
    private record Entry(Instant at, String kind, String id, String reason, Long outOfServiceMinutes) {
    }
}
