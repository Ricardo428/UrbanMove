package es.ulpgc.urbanmove.analytics.demand;

import java.util.Set;

/** Tipos de recurso del mart de demanda. UNKNOWN: eventos anteriores a que existiera vehicleType. */
public final class VehicleTypes {

    public static final String UNKNOWN = "UNKNOWN";

    /** Los que se pueden pedir en una consulta (docs/apis/api-analytics.md). */
    public static final Set<String> QUERYABLE = Set.of("BIKE", "SCOOTER");

    /** Los que se pueden guardar. */
    public static final Set<String> STORABLE = Set.of("BIKE", "SCOOTER", UNKNOWN);

    private VehicleTypes() {
    }
}
