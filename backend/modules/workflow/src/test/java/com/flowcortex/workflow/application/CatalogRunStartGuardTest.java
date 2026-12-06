package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.llm.api.CapabilityState;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class CatalogRunStartGuardTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID WORKFLOW = UUID.randomUUID();
    private static final StartContext CONTEXT = new StartContext(false);

    /** A step type that takes its model from the catalog. */
    private static final class RoutedStepExecutor implements StepExecutor {

        @Override
        public String type() {
            return "image.gen";
        }

        @Override
        public Mode mode() {
            return Mode.INLINE;
        }

        @Override
        public Duration maxRuntime() {
            return FailStepExecutor.INLINE_MAX_RUNTIME;
        }

        @Override
        public boolean routesModel() {
            return true;
        }

        @Override
        public String execute(StepContext context) {
            return context.input();
        }
    }

    /** A catalog that answers from maps and records every resolve it is asked. */
    private static final class FakeCatalog implements ModelCatalog {

        final Map<String, CapabilityState> states = new HashMap<>();
        final Map<String, ModelResolution> resolutions = new HashMap<>();
        final List<String> resolved = new ArrayList<>();

        @Override
        public ModelResolution resolve(String capability, String pin) {
            resolved.add(capability);
            return resolutions.getOrDefault(capability, new ModelResolution.ModelLess(capability));
        }

        @Override
        public CapabilityState capabilityState(String capability) {
            return states.getOrDefault(capability, CapabilityState.ON);
        }
    }

    private final FakeCatalog catalog = new FakeCatalog();
    private final StepExecutorRegistry registry = new StepExecutorRegistry(
            List.of(new EchoStepExecutor(), new FailStepExecutor(), new RoutedStepExecutor()));
    private final CatalogRunStartGuard guard = new CatalogRunStartGuard(catalog, registry);

    private static StepDef step(int order, String type) {
        return new StepDef(order, "s" + order, type, null, null);
    }

    private static StepDef iterate(int order, String childType) {
        return new StepDef(order, "s" + order, "iterate",
                "{\"child\":{\"type\":\"" + childType + "\"},\"maxItems\":3}", null);
    }

    private UnprocessableEntityException refusal(StepDef... steps) {
        assertThatThrownBy(() -> guard.check(OWNER, WORKFLOW, List.of(steps), CONTEXT))
                .isInstanceOf(UnprocessableEntityException.class);
        try {
            guard.check(OWNER, WORKFLOW, List.of(steps), CONTEXT);
        } catch (UnprocessableEntityException e) {
            return e;
        }
        throw new AssertionError("not refused");
    }

    @Test
    void aSwitchedOffTypeIsRefusedUnderItsStep() {
        catalog.states.put("echo", CapabilityState.OFF);

        UnprocessableEntityException refused = refusal(step(1, "fail"), step(2, "echo"));

        assertThat(refused.getCode()).isEqualTo(CatalogRunStartGuard.CODE_SWITCHED_OFF);
        assertThat(refused.getErrors()).containsOnlyKeys("step2");
        assertThat(refused.getErrors().get("step2").code()).isEqualTo("workflow.catalog.switchedOff");
        assertThat(refused.getErrors().get("step2").args()).containsExactly(2, "echo");
    }

    @Test
    void everyOffStepIsListed() {
        catalog.states.put("echo", CapabilityState.OFF);

        UnprocessableEntityException refused = refusal(step(1, "echo"), step(2, "fail"), step(3, "echo"));

        assertThat(refused.getErrors()).containsOnlyKeys("step1", "step3");
        assertThat(refused.getDetail().args()).containsExactly(1, "echo");
    }

    @Test
    void anIterateStepWhoseChildIsSwitchedOffIsRefused() {
        catalog.states.put("translate", CapabilityState.OFF);

        UnprocessableEntityException refused = refusal(step(1, "echo"), iterate(2, "translate"));

        assertThat(refused.getCode()).isEqualTo(CatalogRunStartGuard.CODE_SWITCHED_OFF);
        assertThat(refused.getErrors()).containsOnlyKeys("step2");
        assertThat(refused.getErrors().get("step2").args()).containsExactly(2, "translate");
    }

    @Test
    void anUnprimedCatalogRefusesNoNonRoutedStep() {
        catalog.states.put("echo", CapabilityState.UNPRIMED);
        catalog.states.put("translate", CapabilityState.UNPRIMED);

        assertThatCode(() -> guard.check(OWNER, WORKFLOW, List.of(step(1, "echo"), iterate(2, "translate")), CONTEXT))
                .doesNotThrowAnyException();
        assertThat(catalog.resolved).isEmpty();
    }

    @Test
    void aRoutedStepWithNoModelIsRefusedNamingTheCode() {
        catalog.resolutions.put("image.gen",
                new ModelResolution.Refused(ModelResolution.Code.NO_MODEL, "image.gen", List.of()));

        UnprocessableEntityException refused = refusal(step(1, "image.gen"));

        assertThat(refused.getCode()).isEqualTo(CatalogRunStartGuard.CODE_MODEL_UNRESOLVED);
        assertThat(refused.getErrors()).containsOnlyKeys("step1");
        assertThat(refused.getErrors().get("step1").code()).isEqualTo("workflow.catalog.modelUnresolved");
        assertThat(refused.getErrors().get("step1").args()).containsExactly(1, "NO_MODEL", "image.gen");
    }

    @Test
    void aRoutedStepWithSeveralRunnableModelsIsRefusedNamingAmbiguous() {
        catalog.resolutions.put("image.gen",
                new ModelResolution.Refused(ModelResolution.Code.AMBIGUOUS, "image.gen", List.of("a", "b")));

        UnprocessableEntityException refused = refusal(step(1, "echo"), step(2, "image.gen"));

        assertThat(refused.getCode()).isEqualTo(CatalogRunStartGuard.CODE_MODEL_UNRESOLVED);
        assertThat(refused.getErrors().get("step2").args()).containsExactly(2, "AMBIGUOUS", "image.gen");
    }

    @Test
    void aRoutedStepThatResolvesPasses() {
        catalog.resolutions.put("image.gen", new ModelResolution.Resolved("image.gen", "m1", "fal", "image"));

        assertThatCode(() -> guard.check(OWNER, WORKFLOW, List.of(step(1, "image.gen")), CONTEXT))
                .doesNotThrowAnyException();
        assertThat(catalog.resolved).containsExactly("image.gen");
    }

    @Test
    void anUnloadedCatalogRefusesARoutedStepWith503() {
        catalog.states.put("image.gen", CapabilityState.UNPRIMED);
        catalog.resolutions.put("image.gen",
                new ModelResolution.Refused(ModelResolution.Code.CATALOG_UNAVAILABLE, "image.gen", List.of()));

        assertThatThrownBy(() -> guard.check(OWNER, WORKFLOW, List.of(step(1, "image.gen")), CONTEXT))
                .isInstanceOfSatisfying(LocalizedStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getDetailMessageCode()).isEqualTo("catalog.unavailable");
                });
    }

    @Test
    void aStepThatIsNotRoutedIsNeverResolved() {
        catalog.resolutions.put("echo",
                new ModelResolution.Refused(ModelResolution.Code.NO_MODEL, "echo", List.of()));

        assertThatCode(() -> guard.check(OWNER, WORKFLOW, List.of(step(1, "echo")), CONTEXT))
                .doesNotThrowAnyException();
        assertThat(catalog.resolved).isEmpty();
    }

    @Test
    void theRefusalOfAnUnreadyProviderNamesNoProvider() {
        // The resolver turns a row whose provider is not ready into NO_MODEL; the text holds the code and the
        // capability, never the provider.
        catalog.resolutions.put("image.gen",
                new ModelResolution.Refused(ModelResolution.Code.NO_MODEL, "image.gen", List.of()));

        UnprocessableEntityException refused = refusal(step(1, "image.gen"));

        assertThat(refused.getDetail().toString()).doesNotContain("fal");
        assertThat(refused.getErrors().get("step1").toString()).doesNotContain("fal");
    }

    @Test
    void aSwitchedOffTypeIsReportedBeforeAnyModelIsResolved() {
        catalog.states.put("echo", CapabilityState.OFF);
        catalog.resolutions.put("image.gen",
                new ModelResolution.Refused(ModelResolution.Code.NO_MODEL, "image.gen", List.of()));

        UnprocessableEntityException refused = refusal(step(1, "echo"), step(2, "image.gen"));

        assertThat(refused.getCode()).isEqualTo(CatalogRunStartGuard.CODE_SWITCHED_OFF);
        assertThat(refused.getDetail().code()).isEqualTo("workflow.catalog.switchedOff");
        assertThat(catalog.resolved).isEmpty();
    }
}
