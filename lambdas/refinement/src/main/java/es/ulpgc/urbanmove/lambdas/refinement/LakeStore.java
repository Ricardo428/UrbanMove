package es.ulpgc.urbanmove.lambdas.refinement;

import java.util.List;

/** El bucket del Data Lake. En producción es S3; en las pruebas, un mapa en memoria. */
public interface LakeStore {

    /** Las claves que empiezan por el prefijo, ordenadas. */
    List<String> list(String prefix);

    /** Lanza una excepción si la clave no existe o no se puede leer. */
    String read(String key);

    /** Debe ser idempotente: escribir dos veces la misma clave deja el mismo objeto. */
    void write(String key, String content);

    /** No falla si la clave no existe. */
    void delete(String key);
}
