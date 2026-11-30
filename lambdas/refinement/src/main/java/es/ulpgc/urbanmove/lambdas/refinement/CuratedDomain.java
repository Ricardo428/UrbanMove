package es.ulpgc.urbanmove.lambdas.refinement;

import es.ulpgc.urbanmove.events.EventType;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Un dominio de la capa curated: unos hechos con una fila por entidad, listos para agregar en un data mart. Cada
 * dominio dice qué tipos de evento necesita y los convierte en filas; RefinementJob se ocupa de repartirlas por día
 * y de escribirlas.
 */
interface CuratedDomain {

    /** El valor de {@code domain=} en la clave: demand, rides, reservations... */
    String name();

    /** El nombre del fichero de cada día, por ejemplo requests.jsonl. */
    String fileName();

    /** Los tipos de evento de trusted que necesita. */
    Set<EventType> reads();

    /**
     * Cuántos días antes de la ventana necesita leer para unir eventos de días distintos. Un viaje o una reserva
     * acaban casi siempre el mismo día o al siguiente; una orden de mantenimiento puede tardar días en cerrarse.
     * Esos días se leen de trusted tal como está (ya refinado en ejecuciones anteriores), sin volver a refinarlos.
     */
    default int contextDays() {
        return 1;
    }

    /**
     * Las filas del dominio. Deben salir siempre en el mismo orden para el mismo trusted: reconstruir dos veces ha de
     * dejar ficheros idénticos.
     */
    List<Fact> build(TrustedView view);

    /** Una fila: su día (el de su fecha, en UTC) y su JSON en una línea. */
    record Fact(LocalDate day, String json) {
    }
}
