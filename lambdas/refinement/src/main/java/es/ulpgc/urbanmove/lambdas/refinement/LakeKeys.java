package es.ulpgc.urbanmove.lambdas.refinement;

import es.ulpgc.urbanmove.events.EventType;
import java.time.LocalDate;

/**
 * Dónde está cada cosa en el Data Lake (docs/adr-010-ingesta-data-lake.md y adr-013-capas-data-lake-y-data-marts.md).
 * Las tres capas se particionan igual, {@code clave=valor} y por la fecha del evento:
 *
 * <pre>
 * raw/event_date=2026-11-14/event_type=VehicleReserved/source=reservations-service/&lt;eventId&gt;.json
 * trusted/event_type=VehicleReserved/event_date=2026-11-14/events.jsonl
 * curated/domain=demand/event_date=2026-11-14/requests.jsonl
 * quarantine/event_date=2026-11-14/rejected.jsonl
 * </pre>
 */
final class LakeKeys {

    private LakeKeys() {
    }

    static String rawDay(LocalDate day) {
        return "raw/event_date=" + day + "/";
    }

    static String trustedPartition(EventType type, LocalDate day) {
        return "trusted/event_type=" + type.wireName() + "/event_date=" + day + "/";
    }

    static String trustedFile(EventType type, LocalDate day) {
        return trustedPartition(type, day) + "events.jsonl";
    }

    static String quarantineFile(LocalDate day) {
        return "quarantine/event_date=" + day + "/rejected.jsonl";
    }

    static String curatedFile(String domain, LocalDate day, String fileName) {
        return "curated/domain=" + domain + "/event_date=" + day + "/" + fileName;
    }

    /**
     * Marca de la última ejecución completa sobre los días recientes: de ahí sale el {@code dataUpTo} de los marts.
     * La Lambda de marts la lee con esta misma clave (lambdas/marts, LakeKeys): si cambia, cambian las dos.
     */
    static String refinementWatermark() {
        return "curated/_meta/refinement.json";
    }
}
