package es.ulpgc.urbanmove.lambdas.marts;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;

/**
 * Lo que un mart quiere escribir: la ventana que sustituye y sus filas. {@code ignored} cuenta los hechos que cayeron
 * fuera de la ventana y no se enviaron (solo informativo).
 */
record MartPayload(Instant windowFrom, Instant windowTo, List<ObjectNode> rows, int ignored) {
}
