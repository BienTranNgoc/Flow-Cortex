package com.flowcortex.app.media;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * The worker side of a remote step for a test that plays the worker: takes the step's job off a jobs queue and
 * publishes what the worker would send back on the {@code media} exchange.
 */
public final class MediaWorkerSimulator {

    private final RabbitTemplate rabbit;

    public MediaWorkerSimulator(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    /** The job of {@code stepId} from {@code queue}; jobs of other steps that arrive first are dropped. */
    public Message receiveJob(String queue, UUID stepId, Duration wait) {
        Instant deadline = Instant.now().plus(wait);
        while (Instant.now().isBefore(deadline)) {
            Message message = rabbit.receive(queue, 1_000);
            if (message != null && stepId.toString().equals(message.getMessageProperties().getMessageId())) {
                return message;
            }
        }
        throw new AssertionError("No job for step " + stepId + " reached " + queue + " within " + wait);
    }

    /** Sends {@code body} to the {@code media} exchange under {@code routingKey}, correlated with the run. */
    public void publish(String routingKey, String body, UUID runId) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setCorrelationId(runId.toString());
        rabbit.send("media", routingKey, new Message(body.getBytes(StandardCharsets.UTF_8), properties));
    }
}
