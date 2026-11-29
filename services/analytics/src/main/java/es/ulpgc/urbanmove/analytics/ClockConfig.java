package es.ulpgc.urbanmove.analytics;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Reloj de las ventanas de consulta y de refreshed_at. Es un bean para poder sustituirlo en un test. */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
