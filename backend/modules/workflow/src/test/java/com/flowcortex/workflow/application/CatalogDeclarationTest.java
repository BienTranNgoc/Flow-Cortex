package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.flowcortex.llm.api.CapabilityDeclarations;
import com.flowcortex.media.api.MediaJobs;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CatalogDeclarationTest {

    private final CapabilityDeclarations declarations = mock(CapabilityDeclarations.class);

    /** A step type whose executor runs on the model the catalog resolves for it. */
    private static final class RoutedStepExecutor implements StepExecutor {

        @Override
        public String type() {
            return "routed_fake";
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

    @SuppressWarnings("unchecked")
    private Collection<String> modelRouted() {
        ArgumentCaptor<Collection<String>> captured = ArgumentCaptor.forClass(Collection.class);
        verify(declarations).declareModelRouted(captured.capture());
        return captured.getValue();
    }

    @Test
    void aRegisteredExecutorThatRoutesAModelIsDeclaredAndNoOtherType() {
        StepExecutorRegistry registry = new StepExecutorRegistry(List.of(new EchoStepExecutor(),
                new RoutedStepExecutor()));

        new CatalogDeclaration(registry, declarations);

        assertThat(modelRouted()).containsExactly("routed_fake");
    }

    @Test
    void theShippedStepTypesAreNotModelRouted() {
        StepExecutorRegistry registry = new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC());

        new CatalogDeclaration(registry, declarations);

        assertThat(modelRouted()).isEmpty();
        verify(declarations).declare(anyCollection());
    }
}
