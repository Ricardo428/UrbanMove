package es.ulpgc.urbanmove.analytics.overview;

/** Cuántos mensajes hay en una cola. */
public record QueueDepth(String queue, int messages) {
}
