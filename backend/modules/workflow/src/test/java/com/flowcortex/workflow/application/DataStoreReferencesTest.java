package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The {@code {data:KEY}} reference, beside the step references it lives with. */
class DataStoreReferencesTest {

    private static StepDefinition step(int order, String type, String config, String inputRef) {
        return new StepDefinition(order, null, type, config, inputRef);
    }

    @Test
    void theKeyIsReadWholeWithItsDots() {
        assertThat(DataStoreReferences.keyOf("{data:brand.tone-v2}")).contains("brand.tone-v2");
    }

    @Test
    void anythingElseIsNoDataReference() {
        for (String text : new String[] {null, "", "{data:}", "{data:a b}", "{data:..}", "{data:a}x", " {data:a}",
                "{data:a[0]}", "{step:1}", "{data:" + "k".repeat(101) + "}"}) {
            assertThat(DataStoreReferences.keyOf(text)).as("text %s", text).isEmpty();
        }
    }

    @Test
    void aDataReferenceIsNoProblemOnAnyStepAndNamesNoStep() {
        StepReferences.Step first = new StepReferences.Step(UUID.randomUUID(), 1, "a", "{data:brand}");
        StepReferences.Step second = new StepReferences.Step(UUID.randomUUID(), 2, "b", "{data:not a key}");

        assertThat(StepReferences.analyze(List.of(first, second))).containsOnlyKeys(second.id());
        assertThat(StepReferences.resolve(first, List.of(first, second))).isEqualTo(OptionalInt.empty());
        assertThat(StepReferences.canonicalize("{data:brand}", List.of(first, second))).isEqualTo("{data:brand}");
    }

    @Test
    void aKeyIsUnknownUntilItIsStoredOrWrittenByAnEarlierStep() {
        List<StepDefinition> steps = List.of(step(1, "echo", null, "{data:late}"),
                step(2, "data_store.set", "{\"key\":\"late\"}", null),
                step(3, "echo", null, "{data:late}"),
                step(4, "echo", null, "{data:stored}"),
                step(5, "echo", null, "{data:never}"));

        assertThat(DataStoreReferences.unknownKeys(steps, Set.of("stored")))
                .isEqualTo(Map.of(1, "late", 5, "never"));
    }
}
