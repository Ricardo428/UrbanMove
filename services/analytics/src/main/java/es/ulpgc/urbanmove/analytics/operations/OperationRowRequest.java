package es.ulpgc.urbanmove.analytics.operations;

import java.time.LocalDate;

/** Una fila de PUT /marts/operations tal como llega en el JSON, antes de comprobarla. */
public record OperationRowRequest(LocalDate day, String zoneId, String vehicleType, Integer hotspots,
        Integer ordersCreated, Integer ordersCompleted, Integer completedTimed, Long delayMinutes) {
}
