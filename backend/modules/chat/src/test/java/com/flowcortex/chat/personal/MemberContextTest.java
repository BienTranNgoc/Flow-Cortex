package com.flowcortex.chat.personal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.MemoryFactStore;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import com.flowcortex.onboarding.api.OnboardingProfile;
import com.flowcortex.onboarding.api.OnboardingProfiles;
import com.flowcortex.workflow.api.CompletedRuns;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

class MemberContextTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final OnboardingProfiles onboarding = mock(OnboardingProfiles.class);
    private final CompletedRuns runHistory = mock(CompletedRuns.class);
    private final MemoryFactStore facts = mock(MemoryFactStore.class);
    private final ChatMemorySwitch memorySwitch = mock(ChatMemorySwitch.class);
    private final ChatMemoryProperties props = new ChatMemoryProperties(true, Duration.ofMinutes(5),
            Duration.ofMinutes(5), Duration.ofSeconds(30), 2, 100, 10);
    private final InstructionStore instructions = mock(InstructionStore.class);
    private final MemberContext context = new MemberContext(jdbc, onboarding, runHistory, instructions, facts,
            memorySwitch, props);

    private final UUID owner = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();

    @SuppressWarnings("unchecked")
    private void stubStoredStages(String... stages) throws Exception {
        List<ResultSet> rows = new ArrayList<>();
        for (String stage : stages) {
            ResultSet rs = mock(ResultSet.class);
            if (stage == null) {
                when(rs.next()).thenReturn(false);
            } else {
                when(rs.next()).thenReturn(true);
                when(rs.getString(1)).thenReturn(stage);
            }
            rows.add(rs);
        }
        AtomicInteger index = new AtomicInteger();
        org.mockito.Mockito.doAnswer(inv -> {
            ResultSet rs = rows.get(index.getAndIncrement());
            return ((ResultSetExtractor<String>) inv.getArgument(1)).extractData(rs);
        }).when(jdbc).query(anyString(), any(ResultSetExtractor.class), eq(conversation));
    }

    @Test
    void blockUsesStoredStageAndRememberedFactsWhenAvailable() throws Exception {
        OnboardingProfile profile = new OnboardingProfile("beginner", List.of("fashion"), List.of("video"),
                "business", NOW);
        when(onboarding.find(owner)).thenReturn(Optional.of(profile));
        stubStoredStages("returning");
        when(memorySwitch.enabled()).thenReturn(true);
        when(facts.newest(owner, 10)).thenReturn(List.of(new Fact(UUID.randomUUID(), "brand", "Brand", "Acme", NOW)));

        String block = context.block(owner, conversation);

        assertThat(block).contains("has finished runs before").contains("Acme");
        verify(runHistory, never()).hasCompletedRun(any());
    }

    @Test
    void blockCarriesTheMembersInstructionsAndLeavesThemOutWhenTheyCannotBeRead() throws Exception {
        when(onboarding.find(owner)).thenReturn(Optional.empty());
        when(runHistory.hasCompletedRun(owner)).thenThrow(new IllegalStateException("down"));
        stubStoredStages(null, null);
        when(instructions.find(owner)).thenReturn(Optional.of("Keep it short"))
                .thenThrow(new IllegalStateException("db"));

        assertThat(context.block(owner, conversation)).contains("<<<PREFERENCES>>>\nKeep it short\n<<<END>>>");
        assertThat(context.block(owner, conversation)).isEmpty();
    }

    @Test
    void blockSettlesComputedStageWhenNotStoredAndHandlesReturningEmptyAfterUpdate() throws Exception {
        OnboardingProfile profile = new OnboardingProfile("beginner", List.of(), List.of(), null, NOW);
        when(onboarding.find(owner)).thenReturn(Optional.of(profile));
        when(runHistory.hasCompletedRun(owner)).thenReturn(true);
        when(memorySwitch.enabled()).thenReturn(false);
        stubStoredStages(null, "returning");

        String block = context.block(owner, conversation);
        assertThat(block).contains("has finished runs before");
        verify(jdbc).update(anyString(), eq("returning"), eq(conversation));

        stubStoredStages(null, null);
        String fallback = context.block(owner, conversation);
        assertThat(fallback).contains("has finished runs before");
    }

    @Test
    void blockReturnsNeutralWhenStageCannotBeReadOrIsNeutralOrSettleFails() throws Exception {
        when(onboarding.find(owner)).thenThrow(new IllegalStateException("down"));
        when(memorySwitch.enabled()).thenReturn(true);
        when(facts.newest(owner, 10)).thenThrow(new IllegalStateException("db"));
        org.mockito.Mockito.doThrow(new IllegalStateException("db"))
                .when(jdbc).query(anyString(), any(ResultSetExtractor.class), eq(conversation));

        assertThat(context.block(owner, conversation)).isEmpty();

        org.mockito.Mockito.reset(onboarding, runHistory, jdbc);
        when(onboarding.find(owner)).thenReturn(Optional.empty());
        when(runHistory.hasCompletedRun(owner)).thenThrow(new IllegalStateException("down"));
        when(memorySwitch.enabled()).thenReturn(false);
        stubStoredStages((String) null);
        assertThat(context.block(owner, conversation)).isEmpty();

        org.mockito.Mockito.reset(runHistory, jdbc);
        when(runHistory.hasCompletedRun(owner)).thenReturn(true);
        stubStoredStages((String) null);
        when(jdbc.update(anyString(), eq("returning"), eq(conversation))).thenThrow(new IllegalStateException("lock"));
        assertThat(context.block(owner, conversation)).isEmpty();
    }

    @Test
    void stageComputesWithoutSettlingAndWireFormatsAllEnumValues() {
        when(onboarding.find(owner)).thenReturn(Optional.of(
                new OnboardingProfile("pro", List.of(), List.of(), null, null)));
        when(runHistory.hasCompletedRun(owner)).thenReturn(false);

        assertThat(context.stage(owner)).isEqualTo(Stage.NEW);
        assertThat(Stage.NEW.wire()).isEqualTo("new");
        assertThat(Stage.ACTIVATING.wire()).isEqualTo("activating");
        assertThat(Stage.RETURNING.wire()).isEqualTo("returning");
        assertThat(Stage.NEUTRAL.wire()).isEqualTo("neutral");
        verify(jdbc, never()).update(anyString(), any(), any());
    }
}
