package es.ulpgc.urbanmove.lambdas.marts;

import java.time.Instant;

/** Un data mart: sabe qué leer de curated y cómo agregarlo en las filas que Analytics espera (api-analytics.md, 10). */
interface Mart {

    /** El nombre en la URL: PUT /api/v1/analytics/marts/{name}. */
    String name();

    /** @param lookbackDays días hacia atrás, contando hoy, que se reconstruyen */
    MartPayload build(LakeReader lake, Instant now, int lookbackDays);
}
