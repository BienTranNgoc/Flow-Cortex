package com.flowcortex.workflow.application;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.RunStartGuard;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Refuses a run with a delivery step whose channel is switched off, or for which the one starting it has no usable
 * destination, before any step is paid for. That only the workflow's owner starts one is
 * {@link ConnectorStepOwnerGuard}'s rule.
 */
@Component
@Order(1)
class DeliveryReadinessGuard implements RunStartGuard {

    static final String CODE = "DELIVERY_NOT_READY";

    private final DeliverySteps delivery;

    DeliveryReadinessGuard(DeliverySteps delivery) {
        this.delivery = delivery;
    }

    @Override
    public void check(UUID ownerId, UUID workflowId, List<StepDef> steps, StartContext context) {
        for (StepDef step : steps) {
            DeliveryChannel channel = delivery.channelOf(step.type());
            if (channel == null) {
                continue;
            }
            if (!channel.enabled()) {
                throw DeliveryStepExecutor.switchedOff();
            }
            try {
                channel.requireReady(ownerId);
            } catch (StepFailedException e) {
                LocalizedMessage message = switch (channel.name()) {
                    case "telegram" -> new LocalizedMessage("workflow.deliveryNotReady.telegram", step.order());
                    case "email" -> new LocalizedMessage("workflow.deliveryNotReady.email", step.order());
                    case "slack" -> new LocalizedMessage("workflow.deliveryNotReady.slack", step.order());
                    default -> throw new IllegalStateException("No message for channel " + channel.name(), e);
                };
                throw new UnprocessableEntityException(message, CODE, Map.of("step" + step.order(), message));
            }
        }
    }
}
