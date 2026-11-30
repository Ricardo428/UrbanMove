package es.ulpgc.urbanmove.lambdas.marts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Lee los hechos de un dominio de curated (JSON por líneas, un fichero por día). */
final class CuratedFacts {

    private static final ObjectMapper JSON = new ObjectMapper();

    private CuratedFacts() {
    }

    /** Los hechos de los días de {@code from} a {@code to}, ambos incluidos, día a día. */
    static List<Fact> read(LakeReader lake, String domain, LocalDate from, LocalDate to) {
        List<Fact> facts = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            for (String key : lake.list(LakeKeys.curatedDay(domain, day))) {
                for (String line : lake.read(key).split("\n")) {
                    if (!line.isBlank()) {
                        facts.add(new Fact(parse(line, key), key));
                    }
                }
            }
        }
        return facts;
    }

    private static JsonNode parse(String line, String key) {
        try {
            return JSON.readTree(line);
        } catch (IOException e) {
            throw new IllegalStateException("Línea que no es JSON en " + key, e);
        }
    }

    /** Un hecho y el fichero del que sale (para que los errores digan dónde mirar). */
    record Fact(JsonNode json, String key) {

        String text(String field) {
            JsonNode value = json.get(field);
            if (value == null || value.isNull() || value.asText().isBlank()) {
                throw new IllegalStateException("Falta " + field + " en un hecho de " + key);
            }
            return value.asText();
        }

        Instant instant(String field) {
            try {
                return Instant.parse(text(field));
            } catch (java.time.format.DateTimeParseException e) {
                throw new IllegalStateException(field + " no es una fecha válida en un hecho de " + key);
            }
        }

        int integer(String field) {
            try {
                return Integer.parseInt(text(field));
            } catch (NumberFormatException e) {
                throw new IllegalStateException(field + " no es un entero en un hecho de " + key);
            }
        }

        BigDecimal decimal(String field) {
            try {
                return new BigDecimal(text(field));
            } catch (NumberFormatException e) {
                throw new IllegalStateException(field + " no es un número en un hecho de " + key);
            }
        }
    }
}
