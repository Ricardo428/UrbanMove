package es.ulpgc.urbanmove.lambdas.marts;

import java.time.LocalDate;

/** Las claves de la capa curated que lee esta Lambda. Las escribe lambdas/refinement (LakeKeys) y hay que mantenerlas iguales. */
final class LakeKeys {

    private LakeKeys() {
    }

    /** Los ficheros de un dominio de curated en un día: curated/domain=demand/event_date=2026-11-20/ */
    static String curatedDay(String domain, LocalDate day) {
        return "curated/domain=" + domain + "/event_date=" + day + "/";
    }

    /** Hasta cuándo ha leído el refinado el lago ({"refinedUpTo": "..."}); no existe hasta su primera ejecución. */
    static String refinementWatermark() {
        return "curated/_meta/refinement.json";
    }
}
