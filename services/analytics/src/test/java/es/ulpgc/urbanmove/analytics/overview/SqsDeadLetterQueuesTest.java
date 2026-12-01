package es.ulpgc.urbanmove.analytics.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesResponse;
import software.amazon.awssdk.services.sqs.model.ListQueuesRequest;
import software.amazon.awssdk.services.sqs.model.ListQueuesResponse;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

class SqsDeadLetterQueuesTest {

    private static final String BASE = "http://localstack:4566/000000000000/";

    private final SqsClient sqs = mock(SqsClient.class);
    private final SqsDeadLetterQueues queues = new SqsDeadLetterQueues(sqs, "urbanmove-");

    @Test
    void readsOnlyTheDlqQueuesOfThePrefixSortedByNameWithTheirVisibleMessages() {
        when(sqs.listQueues(any(ListQueuesRequest.class))).thenReturn(ListQueuesResponse.builder()
                .queueUrls(BASE + "urbanmove-history", BASE + "urbanmove-history-dlq",
                        BASE + "urbanmove-datalake-ingest-dlq")
                .build());
        when(sqs.getQueueAttributes(any(GetQueueAttributesRequest.class))).thenAnswer(call -> {
            GetQueueAttributesRequest request = call.getArgument(0);
            String messages = request.queueUrl().endsWith("history-dlq") ? "5" : "2";
            return GetQueueAttributesResponse.builder()
                    .attributes(Map.of(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, messages)).build();
        });

        List<QueueDepth> depths = queues.depths();

        assertThat(depths).containsExactly(new QueueDepth("urbanmove-datalake-ingest-dlq", 2),
                new QueueDepth("urbanmove-history-dlq", 5));
        verify(sqs, never()).getQueueAttributes(GetQueueAttributesRequest.builder()
                .queueUrl(BASE + "urbanmove-history")
                .attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES).build());
    }

    @Test
    void followsThePagesOfTheQueueList() {
        when(sqs.listQueues(any(ListQueuesRequest.class)))
                .thenReturn(ListQueuesResponse.builder().queueUrls(BASE + "urbanmove-a-dlq").nextToken("t2").build())
                .thenReturn(ListQueuesResponse.builder().queueUrls(BASE + "urbanmove-b-dlq").build());
        when(sqs.getQueueAttributes(any(GetQueueAttributesRequest.class))).thenReturn(GetQueueAttributesResponse
                .builder().attributes(Map.of(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, "0")).build());

        assertThat(queues.depths()).extracting(QueueDepth::queue)
                .containsExactly("urbanmove-a-dlq", "urbanmove-b-dlq");
    }

    @Test
    void anErrorOfSqsBecomesUnavailable() {
        when(sqs.listQueues(any(ListQueuesRequest.class))).thenThrow(SdkClientException.create("sin red"));

        assertThatThrownBy(queues::depths).isInstanceOf(DeadLetterQueues.DeadLetterQueuesUnavailableException.class);
    }

    @Test
    void withoutQueuesTheListIsEmpty() {
        when(sqs.listQueues(any(ListQueuesRequest.class))).thenReturn(ListQueuesResponse.builder().build());

        assertThat(queues.depths()).isEmpty();
    }
}
