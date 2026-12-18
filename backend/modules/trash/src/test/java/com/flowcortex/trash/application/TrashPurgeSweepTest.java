package com.flowcortex.trash.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.trash.api.PurgeOutcome;
import com.flowcortex.trash.api.RestoreOutcome;
import com.flowcortex.trash.api.TrashItemRef;
import com.flowcortex.trash.api.TrashProvider;
import com.flowcortex.trash.application.TrashItemActions.Result;
import com.flowcortex.trash.application.TrashItemActions.Status;
import com.flowcortex.trash.application.TrashPurgeSweep.Limits;
import com.flowcortex.trash.infrastructure.TrashEntryStore;
import com.flowcortex.trash.infrastructure.TrashEntryStore.ExpiredEntry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TrashPurgeSweepTest {

    private static final Instant NOW = Instant.parse("2026-10-10T12:00:00Z");
    private static final TrashProperties PROPS_ON = new TrashProperties(true, Duration.ofDays(30), Duration.ofDays(3),
            Duration.ofHours(2), Duration.ofHours(1));
    private static final TrashProperties PROPS_OFF = new TrashProperties(false, Duration.ofDays(30), Duration.ofDays(3),
            Duration.ofHours(2), Duration.ofHours(1));

    private final TrashEntryStore store = mock(TrashEntryStore.class);
    private final TrashItemActions actions = mock(TrashItemActions.class);

    @Test
    void limitsValidatePositiveBatchAndCapAndNonNegativeBudget() {
        assertThatThrownBy(() -> new Limits(0, 1, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Limits(1, 0, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Limits(1, 1, Duration.ofMillis(-1))).isInstanceOf(IllegalArgumentException.class);

        Limits valid = new Limits(10, 5, Duration.ZERO);
        assertThat(valid.batchSize()).isEqualTo(10);
    }

    @Test
    void exposesJobMetadata() {
        TrashPurgeSweep sweep = new TrashPurgeSweep(store, new TrashProviders(List.of()), actions, PROPS_ON,
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(sweep.name()).isEqualTo("trash.purge-sweep");
        assertThat(sweep.interval()).isEqualTo(Duration.ofHours(2));
        assertThat(sweep.lease()).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void runDoesNothingWhenDisabled() {
        TrashPurgeSweep sweep = new TrashPurgeSweep(store, new TrashProviders(List.of(provider("doc", 10, true))),
                actions, PROPS_OFF, Clock.fixed(NOW, ZoneOffset.UTC));

        sweep.run();

        verifyNoInteractions(store, actions);
    }

    @Test
    void runSweepsBatchesAcrossProvidersAndCountsOutcomes() {
        TrashProvider doc = provider("doc", 10, true);
        TrashProvider note = provider("note", 20, false);
        TrashPurgeSweep sweep = new TrashPurgeSweep(store, new TrashProviders(List.of(doc, note)), actions, PROPS_ON,
                Clock.fixed(NOW, ZoneOffset.UTC), new Limits(2, 10, Duration.ofMinutes(5)));

        ExpiredEntry e1 = new ExpiredEntry(UUID.randomUUID(), "1", NOW.minus(Duration.ofDays(40)));
        ExpiredEntry e2 = new ExpiredEntry(UUID.randomUUID(), "2", NOW.minus(Duration.ofDays(39)));
        ExpiredEntry e3 = new ExpiredEntry(UUID.randomUUID(), "3", NOW.minus(Duration.ofDays(38)));
        ExpiredEntry e4 = new ExpiredEntry(UUID.randomUUID(), "4", NOW.minus(Duration.ofDays(37)));

        when(store.expiredBatch(eq("doc"), any(), any(), eq(Optional.empty()), eq(2))).thenReturn(List.of(e1, e2));
        when(store.expiredBatch(eq("doc"), any(), any(), eq(Optional.of(e2)), eq(2))).thenReturn(List.of(e3));
        when(store.expiredBatch(eq("note"), any(), eq(Optional.empty()), eq(Optional.empty()), eq(2)))
                .thenReturn(List.of(e4));

        when(actions.purgeExpired(eq(doc), eq(e1.id()), any(), any())).thenReturn(Result.of(Status.SUCCEEDED));
        when(actions.purgeExpired(eq(doc), eq(e2.id()), any(), any()))
                .thenReturn(new Result(Status.BLOCKED, "busy", null));
        when(actions.purgeExpired(eq(doc), eq(e3.id()), any(), any()))
                .thenReturn(new Result(Status.FAILED, null, new RuntimeException("boom")));
        when(actions.purgeExpired(eq(note), eq(e4.id()), any(), any())).thenReturn(Result.of(Status.NOT_FOUND));

        sweep.run();

        verify(store).countExpiredOutside(eq(List.of("doc", "note")), any());
        verify(store).countExpiredUnreminded(eq(List.of("doc")), any());
    }

    @Test
    void runStopsWhenMaxBatchesIsReached() {
        TrashProvider doc = provider("doc", 10, false);
        TrashPurgeSweep sweep = new TrashPurgeSweep(store, new TrashProviders(List.of(doc)), actions, PROPS_ON,
                Clock.fixed(NOW, ZoneOffset.UTC), new Limits(1, 1, Duration.ofMinutes(5)));

        ExpiredEntry e1 = new ExpiredEntry(UUID.randomUUID(), "1", NOW.minus(Duration.ofDays(40)));
        when(store.expiredBatch(eq("doc"), any(), any(), any(), eq(1))).thenReturn(List.of(e1));
        when(actions.purgeExpired(eq(doc), eq(e1.id()), any(), any())).thenReturn(Result.of(Status.SUCCEEDED));

        sweep.run();

        verify(actions).purgeExpired(eq(doc), eq(e1.id()), any(), any());
    }

    @Test
    void runStopsWhenTimeBudgetIsExhausted() {
        TrashProvider doc = provider("doc", 10, false);
        Clock advancing = mock(Clock.class);
        when(advancing.instant()).thenReturn(NOW, NOW.plusSeconds(10));

        TrashPurgeSweep sweep = new TrashPurgeSweep(store, new TrashProviders(List.of(doc)), actions, PROPS_ON,
                advancing, new Limits(2, 5, Duration.ofSeconds(5)));

        ExpiredEntry e1 = new ExpiredEntry(UUID.randomUUID(), "1", NOW.minus(Duration.ofDays(40)));
        when(store.expiredBatch(eq("doc"), any(), any(), any(), anyInt())).thenReturn(List.of(e1));
        when(actions.purgeExpired(eq(doc), eq(e1.id()), any(), any())).thenReturn(Result.of(Status.SUCCEEDED));

        sweep.run();

        verify(actions).purgeExpired(eq(doc), eq(e1.id()), any(), any());
    }

    @Test
    void runHandlesEmptyBatch() {
        TrashProvider doc = provider("doc", 10, false);
        TrashPurgeSweep sweep = new TrashPurgeSweep(store, new TrashProviders(List.of(doc)), actions, PROPS_ON,
                Clock.fixed(NOW, ZoneOffset.UTC));

        when(store.expiredBatch(eq("doc"), any(), any(), any(), anyInt())).thenReturn(List.of());

        sweep.run();

        verifyNoInteractions(actions);
    }

    private static TrashProvider provider(String type, int rank, boolean reminds) {
        return new TrashProvider() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public int purgeRank() {
                return rank;
            }

            @Override
            public boolean remindsBeforeExpiry() {
                return reminds;
            }

            @Override
            public RestoreOutcome restore(TrashItemRef item) {
                return new RestoreOutcome.Restored();
            }

            @Override
            public PurgeOutcome purge(TrashItemRef item) {
                return new PurgeOutcome.Purged();
            }
        };
    }
}
