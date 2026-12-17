package com.flowcortex.workflow.application;

import com.flowcortex.llm.api.CapabilityState;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.RunStartGuard;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Refuses a start, retry or re-run whose steps the model catalog cannot serve: a step whose type, or whose iterate
 * child type, is switched off ({@value #CODE_SWITCHED_OFF}), then a step of a model-routed type for which no single
 * model resolves ({@value #CODE_MODEL_UNRESOLVED}, or 503 {@code catalog.unavailable} while the snapshot is not
 * loaded). Every failing step is reported as {@code errors["step<order>"]}. While the snapshot is not loaded the
 * switch refuses nothing, and a step that is not model-routed is never resolved. Runs after the media check and
 * before every other guard, so it refuses before any cost is acknowledged.
 */
@Component
@Order(-1)
public class CatalogRunStartGuard implements RunStartGuard {

    static final String CODE_SWITCHED_OFF = "CAPABILITY_SWITCHED_OFF";
    static final String CODE_MODEL_UNRESOLVED = "MODEL_UNRESOLVED";

    private final ModelCatalog modelCatalog;
    private final StepExecutorRegistry registry;
    private final LlmTextProperties llmTextProperties;

    public CatalogRunStartGuard(ModelCatalog modelCatalog, StepExecutorRegistry registry) {
        this(modelCatalog, registry, LlmTextProperties.DEFAULTS);
    }

    @Autowired
    CatalogRunStartGuard(ModelCatalog modelCatalog, StepExecutorRegistry registry,
            LlmTextProperties llmTextProperties) {
        this.modelCatalog = modelCatalog;
        this.registry = registry;
        this.llmTextProperties = llmTextProperties;
    }

    @Override
    public void check(UUID ownerId, UUID workflowId, List<StepDef> steps, StartContext context) {
        refuseSwitchedOff(steps);
        refuseUnresolved(steps);
    }

    private void refuseSwitchedOff(List<StepDef> steps) {
        Map<String, LocalizedMessage> failures = new LinkedHashMap<>();
        for (StepDef step : steps) {
            effectiveTypes(step).stream()
                    .filter(type -> modelCatalog.capabilityState(type) == CapabilityState.OFF)
                    .findFirst()
                    .ifPresent(type -> failures.put("step" + step.order(),
                            new LocalizedMessage("workflow.catalog.switchedOff", step.order(), type)));
        }
        if (!failures.isEmpty()) {
            throw new UnprocessableEntityException(failures.values().iterator().next(), CODE_SWITCHED_OFF, failures);
        }
    }

    private void refuseUnresolved(List<StepDef> steps) {
        Map<String, LocalizedMessage> failures = new LinkedHashMap<>();
        for (StepDef step : steps) {
            Target target = resolveTarget(step);
            if (!registry.modelRoutedTypes().contains(target.type())) {
                continue;
            }
            ModelResolveRequest request = resolveRequestFor(target.type(), target.config());
            if (modelCatalog.resolve(request) instanceof ModelResolution.Refused refused) {
                if (refused.code() == ModelResolution.Code.CATALOG_UNAVAILABLE) {
                    throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                            new LocalizedMessage("catalog.unavailable"));
                }
                // The code and the capability only: a resolver refusal never names a provider or a setting.
                failures.putIfAbsent("step" + step.order(), new LocalizedMessage("workflow.catalog.modelUnresolved",
                        step.order(), refused.code().name(), target.type()));
            }
        }
        if (!failures.isEmpty()) {
            throw new UnprocessableEntityException(failures.values().iterator().next(), CODE_MODEL_UNRESOLVED,
                    failures);
        }
    }

    private ModelResolveRequest resolveRequestFor(String type, String config) {
        LlmTextConfig.Pins pins = LlmTextConfig.readPins(config);
        if (LlmTextStepExecutor.TYPE.equals(type)) {
            return new ModelResolveRequest(type, pins.model(), pins.tier(), llmTextProperties.defaultModel(), true);
        }
        return new ModelResolveRequest(type, pins.model(), pins.tier(), null, false);
    }

    private static Target resolveTarget(StepDef step) {
        if (IterateStepConfig.TYPE.equals(step.type()) && IterateStepConfig.fault(step.config()) == null) {
            IterateStepConfig iterate = IterateStepConfig.parse(step.config());
            return new Target(iterate.childType(), iterate.childConfig());
        }
        return new Target(step.type(), step.config());
    }

    private static List<String> effectiveTypes(StepDef step) {
        return IterateStepConfig.effectiveTypes(step.type(), step.config()).stream().distinct().toList();
    }

    private record Target(String type, String config) {
    }
}
