package com.flowcortex.workflow.application;

import com.flowcortex.llm.api.CapabilityState;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.RunStartGuard;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

    public CatalogRunStartGuard(ModelCatalog modelCatalog, StepExecutorRegistry registry) {
        this.modelCatalog = modelCatalog;
        this.registry = registry;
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
            for (String type : effectiveTypes(step)) {
                if (!registry.modelRoutedTypes().contains(type)) {
                    continue;
                }
                if (modelCatalog.resolve(type, null) instanceof ModelResolution.Refused refused) {
                    if (refused.code() == ModelResolution.Code.CATALOG_UNAVAILABLE) {
                        throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                                new LocalizedMessage("catalog.unavailable"));
                    }
                    // The code and the capability only: a resolver refusal never names a provider or a setting.
                    failures.putIfAbsent("step" + step.order(), new LocalizedMessage("workflow.catalog.modelUnresolved",
                            step.order(), refused.code().name(), type));
                }
            }
        }
        if (!failures.isEmpty()) {
            throw new UnprocessableEntityException(failures.values().iterator().next(), CODE_MODEL_UNRESOLVED,
                    failures);
        }
    }

    private static List<String> effectiveTypes(StepDef step) {
        return IterateStepConfig.effectiveTypes(step.type(), step.config()).stream().distinct().toList();
    }
}
