package es.ulpgc.urbanmove.lambdas.marts;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;

/**
 * Lo que un mart quiere escribir: la ventana que sustituye y sus filas. {@code ignored} cuenta los hechos que cayeron
 * fuera de la ventana y no se enviaron (solo informativo).
 */
record MartPayload(Instant windowFrom, Instant windowTo, List<ObjectNode> rows, int ignored) {

    /** Una fila y la franja a la que pertenece. */
    record Row(Instant bucket, ObjectNode json) {
    }

    /**
     * Un PUT admite como mucho {@code maxRows} filas. Si hay más, se dejan fuera las franjas más antiguas (completas,
     * nunca a medias), que ya se escribieron en ejecuciones anteriores y no cambian, y la ventana se acorta para no
     * borrarlas. Las filas deben venir ordenadas por franja.
     */
    static MartPayload of(Instant windowFrom, Instant windowTo, List<Row> rows, int ignored, int maxRows) {
        int first = 0;
        while (rows.size() - first > maxRows) {
            Instant oldest = rows.get(first).bucket();
            while (first < rows.size() && rows.get(first).bucket().equals(oldest)) {
                first++;
            }
        }
        Instant from = windowFrom;
        if (first > 0 && first < rows.size()) {
            from = rows.get(first).bucket();
        }
        return new MartPayload(from, windowTo, rows.subList(first, rows.size()).stream().map(Row::json).toList(),
                ignored);
    }
}
