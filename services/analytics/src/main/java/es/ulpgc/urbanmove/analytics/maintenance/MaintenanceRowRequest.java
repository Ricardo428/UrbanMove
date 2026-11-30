package es.ulpgc.urbanmove.analytics.maintenance;

import java.time.LocalDate;

/** Una fila de PUT /marts/maintenance tal como llega en el JSON, antes de comprobarla. */
public record MaintenanceRowRequest(LocalDate day, String reason, Integer detected, Integer withdrawn,
        Integer returned, Integer returnedTimed, Long outOfServiceMinutes) {
}
