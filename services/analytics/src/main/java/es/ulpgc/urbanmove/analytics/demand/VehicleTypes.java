package es.ulpgc.urbanmove.analytics.demand;

import java.util.Set;

/** Tipos de recurso del mart de demanda. UNKNOWN: eventos anteriores a que existiera vehicleType. */
final class VehicleTypes {

    static final String UNKNOWN = "UNKNOWN";

    /** Los que se pueden pedir en una consulta (docs/apis/api-analytics.md). */
    static final Set<String> QUERYABLE = Set.of("BIKE", "SCOOTER");

    /** Los que se pueden guardar. */
    static final Set<String> STORABLE = Set.of("BIKE", "SCOOTER", UNKNOWN);

    private VehicleTypes() {
    }
}
