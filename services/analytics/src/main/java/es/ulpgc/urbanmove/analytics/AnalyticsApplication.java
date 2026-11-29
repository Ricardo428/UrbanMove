package es.ulpgc.urbanmove.analytics;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Consultas agregadas para el dashboard y para la Lambda de recolocación. Guarda los data marts en analytics_db y es
 * el único que la toca: la Lambda de data marts le envía cada ventana calculada (docs/apis/api-analytics.md).
 */
@SpringBootApplication
public class AnalyticsApplication {

    public static void main(String[] args) {
        SpringApplication.run(AnalyticsApplication.class, args);
    }
}
