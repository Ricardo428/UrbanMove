package es.ulpgc.urbanmove.analytics.overview;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AnalyticsPropertiesTest {

    private static AnalyticsProperties with(String template, Map<String, Integer> services) {
        return new AnalyticsProperties(template, Duration.ofSeconds(2), services,
                new AnalyticsProperties.Dlq("", "us-east-1", "urbanmove-"));
    }

    @Test
    void theUrlOfAServiceReplacesItsNameAndPort() {
        Map<String, Integer> services = Map.of("relocation-orders", 8091);

        assertThat(with("http://localhost:PORT", services).urlOf("relocation-orders"))
                .isEqualTo("http://localhost:8091");
        assertThat(with("http://NAME:PORT", services).urlOf("relocation-orders"))
                .isEqualTo("http://relocation-orders:8091");
    }

    @Test
    void anUnknownServiceHasNoUrl() {
        assertThat(with("http://localhost:PORT", Map.of("rides", 8087)).urlOf("nope")).isNull();
        assertThat(with("http://localhost:PORT", null).urlOf("rides")).isNull();
    }
}
