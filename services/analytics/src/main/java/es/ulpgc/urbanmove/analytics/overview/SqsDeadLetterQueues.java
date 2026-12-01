package es.ulpgc.urbanmove.analytics.overview;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesResponse;
import software.amazon.awssdk.services.sqs.model.ListQueuesRequest;
import software.amazon.awssdk.services.sqs.model.ListQueuesResponse;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/** Lee de SQS los mensajes visibles de cada cola con el prefijo dado cuyo nombre acaba en -dlq. */
public class SqsDeadLetterQueues implements DeadLetterQueues {

    static final String SUFFIX = "-dlq";

    private final SqsClient sqs;
    private final String prefix;

    public SqsDeadLetterQueues(SqsClient sqs, String prefix) {
        this.sqs = sqs;
        this.prefix = prefix;
    }

    @Override
    public List<QueueDepth> depths() {
        try {
            List<QueueDepth> depths = new ArrayList<>();
            for (String url : queueUrls()) {
                String name = url.substring(url.lastIndexOf('/') + 1);
                if (name.endsWith(SUFFIX)) {
                    depths.add(new QueueDepth(name, messagesIn(url)));
                }
            }
            depths.sort(Comparator.comparing(QueueDepth::queue));
            return depths;
        } catch (SdkException | NumberFormatException e) {
            throw new DeadLetterQueuesUnavailableException(e);
        }
    }

    private List<String> queueUrls() {
        List<String> urls = new ArrayList<>();
        String nextToken = null;
        do {
            ListQueuesResponse page = sqs.listQueues(
                    ListQueuesRequest.builder().queueNamePrefix(prefix).nextToken(nextToken).build());
            urls.addAll(page.queueUrls());
            nextToken = page.nextToken();
        } while (nextToken != null);
        return urls;
    }

    private int messagesIn(String queueUrl) {
        GetQueueAttributesResponse attributes = sqs.getQueueAttributes(GetQueueAttributesRequest.builder()
                .queueUrl(queueUrl)
                .attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES)
                .build());
        return Integer.parseInt(attributes.attributes().get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES));
    }
}
