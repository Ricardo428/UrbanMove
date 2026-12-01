package es.ulpgc.urbanmove.analytics.overview;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuración de las consultas en vivo a los demás servicios y a las colas (prefijo urbanmove.analytics).
 *
 * @param urlTemplate dirección de un servicio, con NAME y PORT donde van su nombre y su puerto: en local
 *                    "http://localhost:PORT"; en Docker Compose "http://NAME:PORT"
 * @param timeout     lo máximo que se espera a cada servicio o cola; pasado eso se da por caído
 * @param services    los servicios que se vigilan, con su puerto, en el orden en que se informan
 * @param dlq         cómo se leen las dead-letter queues
 */
@ConfigurationProperties(prefix = "urbanmove.analytics")
public record AnalyticsProperties(
        @DefaultValue("http://localhost:PORT") String urlTemplate,
        @DefaultValue("2s") Duration timeout,
        Map<String, Integer> services,
        @DefaultValue Dlq dlq) {

    /**
     * @param endpoint URL de LocalStack; vacío en AWS real
     * @param region   región de AWS
     * @param prefix   prefijo de los nombres de las colas; solo se miran las que acaban en -dlq
     */
    public record Dlq(String endpoint, @DefaultValue("us-east-1") String region,
            @DefaultValue("urbanmove-") String prefix) {
    }

    /** La dirección base de un servicio, o null si no está en la lista. */
    public String urlOf(String service) {
        Integer port = services == null ? null : services.get(service);
        if (port == null) {
            return null;
        }
        return urlTemplate.replace("NAME", service).replace("PORT", port.toString());
    }
}
