package com.flowcortex.chat.personal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.api.RememberedFact;
import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.MemoryFactStore;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import com.flowcortex.onboarding.api.OnboardingProfile;
import com.flowcortex.onboarding.api.OnboardingProfiles;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MemberMemoryImplTest {

    private static final Instant AT = Instant.parse("2026-12-12T08:00:00Z");

    private final OnboardingProfiles onboarding = mock(OnboardingProfiles.class);
    private final MemoryFactStore factStore = mock(MemoryFactStore.class);
    private final ChatMemorySwitch memorySwitch = mock(ChatMemorySwitch.class);
    private final ChatMemoryProperties properties = new ChatMemoryProperties(
            true, Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofSeconds(30), 2, 100, 10);
    private final UUID ownerId = UUID.randomUUID();

    private MemberMemoryImpl subject() {
        return new MemberMemoryImpl(onboarding, factStore, memorySwitch, properties);
    }

    @Test
    void promptBlockRendersOnboardingAndFencedFactsWithoutStage() {
        when(onboarding.find(ownerId)).thenReturn(Optional.of(
                new OnboardingProfile("builder", List.of("tech"), List.of("video"), "team", AT)));
        when(memorySwitch.enabled()).thenReturn(true);
        when(factStore.newest(ownerId, 10)).thenReturn(List.of(
                new Fact(UUID.randomUUID(), "tone", "Preferred tone", "Concise", AT)));

        String block = subject().promptBlock(ownerId);

        assertThat(block).contains("About this member (")
                .contains("- Industry: Technology")
                .contains("- AI experience: builds automations and AI workflows")
                .contains("<<<FACTS>>>")
                .contains("- Preferred tone: Concise")
                .contains("<<<END>>>")
                .doesNotContain("- Stage:");
    }

    @Test
    void promptBlockReturnsEmptyWhenNothingToSay() {
        when(onboarding.find(ownerId)).thenReturn(Optional.empty());
        when(memorySwitch.enabled()).thenReturn(true);
        when(factStore.newest(ownerId, 10)).thenReturn(List.of());

        assertThat(subject().promptBlock(ownerId)).isEmpty();
    }

    @Test
    void promptBlockSkipsFactsWhenMemorySwitchIsOff() {
        when(onboarding.find(ownerId)).thenReturn(Optional.of(
                new OnboardingProfile("beginner", List.of(), List.of(), "personal", AT)));
        when(memorySwitch.enabled()).thenReturn(false);

        String block = subject().promptBlock(ownerId);

        assertThat(block).contains("has not used AI tools yet").doesNotContain("<<<FACTS>>>");
        verifyNoInteractions(factStore);
    }

    @Test
    void promptBlockFailsOpenWhenOnboardingThrows() {
        when(onboarding.find(ownerId)).thenThrow(new IllegalStateException("db down"));
        when(memorySwitch.enabled()).thenReturn(true);
        when(factStore.newest(ownerId, 10)).thenReturn(List.of(
                new Fact(UUID.randomUUID(), "brand", "Brand", "Acme", AT)));

        String block = subject().promptBlock(ownerId);

        assertThat(block).contains("<<<FACTS>>>").contains("- Brand: Acme");
    }

    @Test
    void promptBlockFailsOpenWhenFactStoreThrows() {
        when(onboarding.find(ownerId)).thenReturn(Optional.of(
                new OnboardingProfile("tried", List.of("marketing"), List.of(), null, AT)));
        when(memorySwitch.enabled()).thenReturn(true);
        when(factStore.newest(ownerId, 10)).thenThrow(new RuntimeException("timeout"));

        String block = subject().promptBlock(ownerId);

        assertThat(block).contains("- Industry: Marketing").doesNotContain("<<<FACTS>>>");
    }

    @Test
    void factsMapsStoreRowsAndRespectsCapWhenEnabled() {
        UUID factId = UUID.randomUUID();
        when(memorySwitch.enabled()).thenReturn(true);
        when(factStore.newest(ownerId, 10)).thenReturn(List.of(
                new Fact(factId, "lang", "Language", "Vietnamese", AT)));

        List<RememberedFact> result = subject().facts(ownerId);

        assertThat(result).containsExactly(new RememberedFact(factId, "lang", "Language", "Vietnamese", AT));
    }

    @Test
    void factsReturnsEmptyWhenSwitchIsOff() {
        when(memorySwitch.enabled()).thenReturn(false);

        assertThat(subject().facts(ownerId)).isEmpty();
        verifyNoInteractions(factStore);
    }

    @Test
    void nothingRememberedIsUsedForAMemberWhoSwitchedItOff() {
        when(memorySwitch.enabled()).thenReturn(true);
        when(factStore.optedOut(ownerId)).thenReturn(true);

        assertThat(subject().facts(ownerId)).isEmpty();
        assertThat(subject().promptBlock(ownerId)).isEmpty();
        verify(factStore, never()).newest(any(), anyInt());
    }

    @Test
    void factsFailsOpenWhenStoreThrows() {
        when(memorySwitch.enabled()).thenReturn(true);
        when(factStore.newest(ownerId, 10)).thenThrow(new RuntimeException("connection reset"));

        assertThat(subject().facts(ownerId)).isEmpty();
    }
}
