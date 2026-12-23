package com.flowcortex.workflow.application;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.application.provider.DubProperties;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/** The delivery steps, one per {@link DeliveryChannel}. */
@Component
@EnableConfigurationProperties(DeliveryProperties.class)
class DeliverySteps {

    private final Map<String, DeliveryChannel> channels;
    private final List<StepExecutor> executors;

    DeliverySteps(List<DeliveryChannel> channels, DeliveryLedger ledger, WorkflowRunRepository runs,
            RunStepRepository steps, MediaJobs mediaJobs, DubProperties dub, ObjectProvider<StepExecutor> executors) {
        this.channels = channels.stream().collect(Collectors.toUnmodifiableMap(
                channel -> channel.name() + DeliveryStepExecutor.SUFFIX, Function.identity()));
        this.executors = channels.stream().<StepExecutor>map(channel -> new DeliveryStepExecutor(channel, ledger, runs,
                steps, mediaJobs, dub, executors)).toList();
    }

    List<StepExecutor> executors() {
        return executors;
    }

    /** The channel of a delivery step type, or {@code null} for any other type. */
    DeliveryChannel channelOf(String stepType) {
        return channels.get(stepType);
    }
}
