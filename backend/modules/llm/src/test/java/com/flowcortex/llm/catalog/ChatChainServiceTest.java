package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.AdapterStatus;
import com.flowcortex.llm.catalog.ChatChainService.ChatCandidate;
import com.flowcortex.llm.catalog.ChatChainService.ChatChainView;
import com.flowcortex.llm.catalog.SlotChainStore.Chain;
import com.flowcortex.llm.descriptor.SeededModelDescriptors;
import com.flowcortex.llm.gateway.ChatChainProperties;
import com.flowcortex.llm.registry.ModelActivity;
import com.flowcortex.llm.registry.ProviderRegistry;
import com.flowcortex.llm.web.LlmProblemException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ChatChainServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");
    private static final String LITE = "gemini-3.5-flash-lite";
    private static final String FLASH = "gemini-3.8-flash";

    private final SlotChainStore chains = mock(SlotChainStore.class);
    private final ModelActivity activity = mock(ModelActivity.class);
    private final ProviderRegistry providers = mock(ProviderRegistry.class);
    private final ChatChainService service = new ChatChainService(chains,
            new ChatChainProperties("gemini-3.5-flash", 1, List.of()), new SeededModelDescriptors(), activity,
            providers, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void theViewListsOnlyModelsThatStreamAndCallToolsWithTheirState() {
        when(activity.activeByModelKey(any())).thenReturn(Map.of(LITE, false));

        ChatChainView view = service.view();

        assertThat(view.models()).isEmpty();
        assertThat(view.defaultModel()).isEqualTo("gemini-3.5-flash");
        assertThat(view.updatedAt()).isNull();
        assertThat(view.candidates()).containsExactly(
                new ChatCandidate(LITE, "gemini", AdapterStatus.PROVIDER_NOT_REGISTERED, false),
                new ChatCandidate(FLASH, "gemini", AdapterStatus.PROVIDER_NOT_REGISTERED, true),
                new ChatCandidate("ollama/qwen3.5:4b", "ollama", AdapterStatus.PROVIDER_NOT_REGISTERED, true));
    }

    @Test
    void aChainIsSavedInTheOrderGiven() {
        when(chains.find("chat")).thenReturn(Optional.of(new Chain(List.of(FLASH, LITE), NOW)));

        ChatChainView view = service.replace(List.of(FLASH, LITE));

        verify(chains).save("chat", List.of(FLASH, LITE), NOW);
        assertThat(view.models()).containsExactly(FLASH, LITE);
        assertThat(view.updatedAt()).isEqualTo(NOW);
    }

    @Test
    void anEmptyChainGoesBackToTheDefault() {
        service.replace(List.of());

        verify(chains).clear("chat");
        verify(chains, never()).save(any(), any(), any());
    }

    @Test
    void aModelThatCannotCallToolsAnUnknownOneAndARepeatAreRefusedOnModels() {
        assertRefused(List.of(FLASH, "ollama/qwen2.5:3b"), "llm.field.chatModelNotEligible");
        assertRefused(List.of("seed-2-0-mini-260428"), "llm.field.chatModelNotEligible");
        assertRefused(List.of(FLASH, FLASH), "llm.field.chatModelRepeated");
        verify(chains, never()).save(any(), any(), any());
    }

    private void assertRefused(List<String> models, String code) {
        assertThatThrownBy(() -> service.replace(models)).isInstanceOfSatisfying(LlmProblemException.class,
                refused -> assertThat(refused.fieldErrors().get("models").code()).isEqualTo(code));
    }
}
