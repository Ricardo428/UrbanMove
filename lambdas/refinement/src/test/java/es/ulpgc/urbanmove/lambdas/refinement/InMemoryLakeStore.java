package es.ulpgc.urbanmove.lambdas.refinement;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Un Data Lake en memoria para probar sin S3. */
final class InMemoryLakeStore implements LakeStore {

    final Map<String, String> objects = new TreeMap<>();

    @Override
    public List<String> list(String prefix) {
        return objects.keySet().stream().filter(key -> key.startsWith(prefix)).toList();
    }

    @Override
    public String read(String key) {
        String content = objects.get(key);
        if (content == null) {
            throw new IllegalStateException("No existe " + key);
        }
        return content;
    }

    @Override
    public void write(String key, String content) {
        objects.put(key, content);
    }

    @Override
    public void delete(String key) {
        objects.remove(key);
    }

    List<String> keys(String prefix) {
        return list(prefix);
    }
}
