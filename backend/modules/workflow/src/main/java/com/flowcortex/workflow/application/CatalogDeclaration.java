package com.flowcortex.workflow.application;

import com.flowcortex.llm.api.CapabilityDeclarations;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * Tells the model catalog which step types the engine runs: every registered executor type plus the human
 * steps, which have no executor. The catalog compares them with its capability rows. The types whose executor runs on
 * the model the catalog resolves ({@link StepExecutor#routesModel()}) are declared apart; none is today.
 */
@Component
class CatalogDeclaration {

    CatalogDeclaration(StepExecutorRegistry registry, CapabilityDeclarations declarations) {
        Set<String> runnable = new TreeSet<>(registry.knownTypes());
        runnable.addAll(HumanSteps.TYPES);
        declarations.declare(runnable);
        declarations.declareModelRouted(new TreeSet<>(registry.modelRoutedTypes()));
    }
}
