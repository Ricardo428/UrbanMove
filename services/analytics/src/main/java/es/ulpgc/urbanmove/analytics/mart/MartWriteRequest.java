package es.ulpgc.urbanmove.analytics.mart;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

/**
 * Cuerpo de PUT /marts/{mart}: la ventana que se sustituye, hasta dónde ha leído el lago esta construcción y las
 * filas. Cada mart interpreta sus filas, así que llegan sin tipo.
 */
public record MartWriteRequest(Instant windowFrom, Instant windowTo, Instant dataUpTo, JsonNode rows) {
}
