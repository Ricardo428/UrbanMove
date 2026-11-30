package es.ulpgc.urbanmove.lambdas.marts;

import java.util.List;

/** Lectura del Data Lake. Esta Lambda no escribe nada en él. */
interface LakeReader {

    /** Las claves que empiezan por el prefijo, ordenadas. */
    List<String> list(String prefix);

    String read(String key);
}
