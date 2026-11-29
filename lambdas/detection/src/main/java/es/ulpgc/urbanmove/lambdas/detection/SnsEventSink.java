package es.ulpgc.urbanmove.lambdas.detection;

import java.net.URI;
import java.util.Map;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.MessageAttributeValue;

/** Publica los eventos en el tópico del bus, igual que el relay de libs/messaging. */
final class SnsEventSink implements DetectionJob.EventSink {

    private final SnsClient sns;
    private final String topicArn;

    SnsEventSink(SnsClient sns, String topicArn) {
        this.sns = sns;
        this.topicArn = topicArn;
    }

    /**
     * Lee el tópico de TOPIC_ARN. SNS_ENDPOINT solo se define en local (LocalStack): en AWS se deja vacío y el SDK
     * usa el SNS de verdad. Región y credenciales las pone Lambda (AWS_REGION, rol de ejecución).
     */
    static SnsEventSink fromEnvironment() {
        String topicArn = System.getenv("TOPIC_ARN");
        if (topicArn == null || topicArn.isBlank()) {
            throw new IllegalStateException("Falta la variable de entorno TOPIC_ARN");
        }
        var builder = SnsClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder());
        String endpoint = System.getenv("SNS_ENDPOINT");
        if (endpoint != null && !endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint));
        }
        return new SnsEventSink(builder.build(), topicArn);
    }

    @Override
    public void publish(String type, String json) {
        // El atributo eventType es el que usan los filter_policy de las suscripciones (lo pone también el relay).
        sns.publish(request -> request
                .topicArn(topicArn)
                .message(json)
                .messageAttributes(Map.of("eventType", MessageAttributeValue.builder()
                        .dataType("String").stringValue(type).build())));
    }
}
