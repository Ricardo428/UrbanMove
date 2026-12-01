package es.ulpgc.urbanmove.analytics.overview;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.SqsClientBuilder;

/**
 * Lo que necesitan la instantánea y la salud del sistema. Las credenciales de AWS se leen de la cadena por defecto del
 * SDK (AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY y AWS_SESSION_TOKEN en AWS Academy; valores ficticios en LocalStack),
 * nunca de la configuración.
 */
@Configuration
@EnableConfigurationProperties(AnalyticsProperties.class)
class OverviewConfig {

    @Bean
    DeadLetterQueues deadLetterQueues(AnalyticsProperties properties) {
        AnalyticsProperties.Dlq dlq = properties.dlq();
        SqsClientBuilder builder = SqsClient.builder()
                .region(Region.of(dlq.region()))
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(properties.timeout().plus(Duration.ofSeconds(1))).build());
        if (dlq.endpoint() != null && !dlq.endpoint().isBlank()) {
            builder.endpointOverride(URI.create(dlq.endpoint()));
        }
        return new SqsDeadLetterQueues(builder.build(), dlq.prefix());
    }
}
