package com.flowcortex;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Verifies the Spring Modulith structure of the application: module
 * boundaries / allowed dependencies.
 *
 * <p>Deliberately does not also generate PlantUML/C4 docs (non-goal) — keep
 * only the structural verification.
 */
class ModularityTests {

    private static final Set<String> ALLOWED_WORKFLOW_CVCHECK_CONSUMERS = Set.of(
            "com.flowcortex.workflow.application.CvCheckRunRecorderAdapter",
            "com.flowcortex.workflow.application.EvaluateCvStepExecutor",
            "com.flowcortex.workflow.application.RecommendJobsStepExecutor"
    );

    private final ApplicationModules modules = ApplicationModules.of(FlowCortexApplication.class);

    @Test
    void verifiesModularStructure() {
        modules.verify();
    }

    @Test
    void workflowReferencesCvcheckOnlyFromAllowedConsumers() {
        var workflow = modules.getModuleByName("workflow").orElseThrow();
        var cvcheck = modules.getModuleByName("cvcheck").orElseThrow();
        var consumers = workflow.getDirectDependencies(modules).stream()
                .filter(dependency -> cvcheck.equals(dependency.getTargetModule()))
                .map(dependency -> outermostClassName(dependency.getSourceType()))
                .distinct()
                .toList();

        assertThat(consumers)
                .as("Remove the workflow -> cvcheck exception and this test when no consumers remain")
                .isNotEmpty()
                .isSubsetOf(ALLOWED_WORKFLOW_CVCHECK_CONSUMERS);
    }

    private static String outermostClassName(JavaClass type) {
        while (type.getEnclosingClass().isPresent()) {
            type = type.getEnclosingClass().orElseThrow();
        }
        return type.getName();
    }
}
