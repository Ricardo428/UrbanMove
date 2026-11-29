package es.ulpgc.urbanmove.analytics.mart;

/** Quien sabe escribir un mart. Cada mart añade el suyo; MartController elige por nombre. */
public interface MartWriter {

    /** El nombre corto de la URL: demand, rides, reservations, maintenance u operations. */
    String name();

    /** Sustituye la ventana entera en una transacción. Lanza ApiException 400 si el cuerpo no es válido. */
    MartWriteResult write(MartWriteRequest request);
}
