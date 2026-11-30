package es.ulpgc.urbanmove.lambdas.refinement;

import es.ulpgc.urbanmove.events.EventEnvelope;
import es.ulpgc.urbanmove.events.EventJson;
import es.ulpgc.urbanmove.events.EventType;
import java.lang.reflect.RecordComponent;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;

/**
 * Decide si un evento de la capa raw pasa a trusted: el sobre se lee, el tipo y la versión son del contrato, el
 * payload trae todos sus campos (menos los que el contrato dice que pueden ir a null) y casa con su clase, y el
 * evento está en la partición que le corresponde por su fecha. Lo que no pasa no se pierde: va a quarantine con el
 * motivo.
 */
final class EventValidator {

    /** Campos que pueden faltar sin que el evento sea inválido (ver los comentarios de cada payload). */
    private static final Map<EventType, Set<String>> OPTIONAL_FIELDS = Map.of(
            EventType.VEHICLE_RESERVED, Set.of("vehicleType"),
            EventType.RIDE_STARTED, Set.of("vehicleType", "reservationId"),
            EventType.VEHICLE_BATTERY_LOW, Set.of("batteryLevelPercent"));

    private EventValidator() {
    }

    /** Un evento aceptado, o el motivo por el que se rechaza (el motivo no lleva datos del evento). */
    record Verdict(EventEnvelope event, EventType type, String rejection) {

        boolean accepted() {
            return rejection == null;
        }

        static Verdict accepted(EventEnvelope event, EventType type) {
            return new Verdict(event, type, null);
        }

        static Verdict rejected(String reason) {
            return new Verdict(null, null, reason);
        }
    }

    /** @param day el día de la partición raw de la que sale el fichero */
    static Verdict validate(String json, LocalDate day) {
        EventEnvelope event;
        try {
            event = EventJson.read(json);
        } catch (RuntimeException e) {
            return Verdict.rejected("no es un evento con sobre válido");
        }
        EventType type = EventType.fromWireName(event.type()).orElse(null);
        if (type == null) {
            return Verdict.rejected("tipo de evento desconocido: " + event.type());
        }
        if (!type.version().equals(event.version())) {
            return Verdict.rejected("versión no soportada para " + event.type() + ": " + event.version());
        }
        if (event.correlationId().isBlank()) {
            return Verdict.rejected("correlationId vacío");
        }
        if (!event.payload().isObject()) {
            return Verdict.rejected("el payload no es un objeto");
        }
        Set<String> optional = OPTIONAL_FIELDS.getOrDefault(type, Set.of());
        for (RecordComponent component : type.payloadClass().getRecordComponents()) {
            if (!optional.contains(component.getName()) && !event.payload().hasNonNull(component.getName())) {
                return Verdict.rejected("al payload de " + event.type() + " le falta " + component.getName());
            }
        }
        try {
            event.payloadAs(type.payloadClass());
        } catch (RuntimeException e) {
            return Verdict.rejected("el payload no encaja con " + type.payloadClass().getSimpleName());
        }
        LocalDate eventDay = event.timestamp().atZone(ZoneOffset.UTC).toLocalDate();
        if (!eventDay.equals(day)) {
            return Verdict.rejected("el evento es del " + eventDay + " pero está en la partición raw del " + day);
        }
        return Verdict.accepted(event, type);
    }
}
