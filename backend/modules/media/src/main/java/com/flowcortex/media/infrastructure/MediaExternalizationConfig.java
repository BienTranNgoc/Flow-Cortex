package com.flowcortex.media.infrastructure;

import com.flowcortex.media.application.MediaJobRequested;
import com.flowcortex.media.application.ProviderJobRequested;
import org.springframework.amqp.core.Correlation;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.boot.amqp.autoconfigure.RabbitTemplateCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.modulith.events.EventExternalizationConfiguration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns each recorded {@link MediaJobRequested} into a job message: the body is the bare job, so
 * the worker reads exactly the job schema, and the message and correlation ids are the job and
 * run ids.
 */
@Configuration(proxyBeanMethods = false)
class MediaExternalizationConfig {

    @Bean
    EventExternalizationConfiguration mediaExternalization() {
        return EventExternalizationConfiguration.externalizing()
                .select(EventExternalizationConfiguration.annotatedAsExternalized())
                .mapping(MediaJobRequested.class, MediaJobRequested::job)
                .routeKey(MediaJobRequested.class,
                        event -> MediaTopologyConfig.mediaJobKey(event.job().capability()))
                .mapping(ProviderJobRequested.class, ProviderJobRequested::job)
                // Keeps the annotation's exchange; only the key changes, per capability.
                .routeKey(ProviderJobRequested.class,
                        event -> MediaTopologyConfig.providerJobKey(event.job().capability()))
                .build();
    }

    /**
     * Spring Modulith 2.1.0 and 2.1.1 compute the headers an externalization configuration
     * declares, then send without them, so the ids are set on the way out, from the job body,
     * unless the message already carries one. The run id goes out as baggage the same way: a
     * resubmitted job is sent with no run in context, and the trace propagator only writes
     * {@code baggage} over it when the context has some.
     */
    @Bean
    RabbitTemplateCustomizer jobMessageIds() {
        return template -> template.addBeforePublishPostProcessors(new JobMessageIds());
    }

    static final class JobMessageIds implements MessagePostProcessor {

        private static final String BAGGAGE = "baggage";
        private static final JsonMapper JSON = JsonMapper.builder().build();

        @Override
        public Message postProcessMessage(Message message) {
            return message;
        }

        @Override
        public Message postProcessMessage(Message message, Correlation correlation, String exchange,
                String routingKey) {
            MessageProperties properties = message.getMessageProperties();
            boolean mediaJob = MediaTopologyConfig.EXCHANGE.equals(exchange)
                    && (MediaTopologyConfig.JOB_KEY.equals(routingKey)
                            || MediaTopologyConfig.RENDER_JOB_KEY.equals(routingKey)
                            || MediaTopologyConfig.AUDIO_JOB_KEY.equals(routingKey)
                            || MediaTopologyConfig.FETCH_JOB_KEY.equals(routingKey)
                            || MediaTopologyConfig.OVERLAY_JOB_KEY.equals(routingKey));
            boolean providerJob = MediaTopologyConfig.PROVIDER_EXCHANGE.equals(exchange)
                    && (MediaTopologyConfig.JOB_KEY.equals(routingKey)
                            || MediaTopologyConfig.VIDEO_JOB_KEY.equals(routingKey));
            if (!mediaJob && !providerJob) {
                return message;
            }
            JsonNode job = JSON.readTree(message.getBody());
            if (properties.getMessageId() == null) {
                properties.setMessageId(job.get("jobId").asString());
                properties.setCorrelationId(job.get("runId").asString());
            }
            if (properties.getHeader(BAGGAGE) == null) {
                properties.setHeader(BAGGAGE, "runId=" + job.get("runId").asString());
            }
            return message;
        }
    }
}
