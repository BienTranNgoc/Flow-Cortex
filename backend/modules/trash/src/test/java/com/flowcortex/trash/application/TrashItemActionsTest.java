package com.flowcortex.trash.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.trash.api.PurgeOutcome;
import com.flowcortex.trash.api.RestoreOutcome;
import com.flowcortex.trash.api.TrashItemRef;
import com.flowcortex.trash.api.TrashProvider;
import com.flowcortex.trash.application.TrashItemActions.EmptyResult;
import com.flowcortex.trash.application.TrashItemActions.Result;
import com.flowcortex.trash.application.TrashItemActions.Status;
import com.flowcortex.trash.domain.TrashRequestRules.ItemRef;
import com.flowcortex.trash.infrastructure.TrashEntryStore;
import com.flowcortex.trash.infrastructure.TrashEntryStore.LockedEntry;
import com.flowcortex.trash.infrastructure.TrashEntryStore.OwnedEntry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class TrashItemActionsTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final Instant DELETED_AT = Instant.parse("2026-09-01T00:00:00Z");

    private final List<String> purgeCalls = new ArrayList<>();

    @Test
    void typesOfOneRankArePurgedByTypeKeyThenRequestPosition() {
        TrashItemActions actions = actions(provider("beta", 10), provider("alpha", 10), provider("late", 20));

        List<Result> results = actions.purgeMany(OWNER, List.of(
                new ItemRef("late", "1"), new ItemRef("beta", "1"), new ItemRef("alpha", "2"),
                new ItemRef("beta", "0"), new ItemRef("alpha", "1")));

        assertThat(purgeCalls).containsExactly("alpha:2", "alpha:1", "beta:1", "beta:0", "late:1");
        assertThat(results).extracting(Result::status)
                .containsOnly(Status.SUCCEEDED).hasSize(5);
    }

    @Test
    void restoreManyHandlesEveryOutcomeAndFailure() {
        TrashEntryStore store = mock(TrashEntryStore.class);
        UUID e1 = UUID.randomUUID();
        UUID e2 = UUID.randomUUID();
        UUID e3 = UUID.randomUUID();
        UUID e4 = UUID.randomUUID();
        UUID e5 = UUID.randomUUID();
        when(store.lockOwned("doc", "1", OWNER)).thenReturn(Optional.of(e1));
        when(store.lockOwned("doc", "2", OWNER)).thenReturn(Optional.of(e2));
        when(store.lockOwned("doc", "3", OWNER)).thenReturn(Optional.of(e3));
        when(store.lockOwned("doc", "4", OWNER)).thenReturn(Optional.of(e4));
        when(store.lockOwned("doc", "5", OWNER)).thenReturn(Optional.of(e5));
        when(store.lockOwned("doc", "6", OWNER)).thenReturn(Optional.empty());

        TrashProvider doc = customProvider("doc", 10, ref -> switch (ref.itemId()) {
            case "1" -> new RestoreOutcome.Restored();
            case "2" -> new RestoreOutcome.Gone();
            case "3" -> new RestoreOutcome.Conflict("conflict.name");
            case "4" -> new RestoreOutcome.Conflict("  ");
            default -> throw new IllegalStateException("provider crash");
        }, ref -> new PurgeOutcome.Purged());

        TrashItemActions actions = new TrashItemActions(store, new TrashProviders(List.of(doc)),
                mock(PlatformTransactionManager.class));

        List<Result> results = actions.restoreMany(OWNER, List.of(
                new ItemRef("doc", "1"),
                new ItemRef("doc", "2"),
                new ItemRef("doc", "3"),
                new ItemRef("doc", "4"),
                new ItemRef("doc", "5"),
                new ItemRef("doc", "6"),
                new ItemRef("missing", "1")));

        assertThat(results.get(0)).isEqualTo(Result.of(Status.SUCCEEDED));
        assertThat(results.get(1)).isEqualTo(Result.of(Status.NOT_FOUND));
        assertThat(results.get(2)).isEqualTo(new Result(Status.CONFLICT, "conflict.name", null));
        assertThat(results.get(3).status()).isEqualTo(Status.FAILED);
        assertThat(results.get(4).status()).isEqualTo(Status.FAILED);
        assertThat(results.get(5)).isEqualTo(Result.of(Status.NOT_FOUND));
        assertThat(results.get(6)).isEqualTo(Result.of(Status.NOT_FOUND));

        verify(store).delete(e1);
        verify(store).delete(e2);
        verify(store, never()).delete(e3);
    }

    @Test
    void purgeHandlesGoneBlockedAndBlankBlockedKey() {
        TrashEntryStore store = mock(TrashEntryStore.class);
        UUID e1 = UUID.randomUUID();
        UUID e2 = UUID.randomUUID();
        UUID e3 = UUID.randomUUID();
        when(store.lockOwned("doc", "1", OWNER)).thenReturn(Optional.of(e1));
        when(store.lockOwned("doc", "2", OWNER)).thenReturn(Optional.of(e2));
        when(store.lockOwned("doc", "3", OWNER)).thenReturn(Optional.of(e3));

        TrashProvider doc = customProvider("doc", 10, ref -> new RestoreOutcome.Restored(), ref -> switch (ref.itemId()) {
            case "1" -> new PurgeOutcome.Gone();
            case "2" -> new PurgeOutcome.Blocked("purge.blocked");
            default -> new PurgeOutcome.Blocked(null);
        });

        TrashItemActions actions = new TrashItemActions(store, new TrashProviders(List.of(doc)),
                mock(PlatformTransactionManager.class));

        assertThat(actions.purge(OWNER, new ItemRef("doc", "1"))).isEqualTo(Result.of(Status.SUCCEEDED));
        assertThat(actions.purge(OWNER, new ItemRef("doc", "2")))
                .isEqualTo(new Result(Status.BLOCKED, "purge.blocked", null));
        assertThat(actions.purge(OWNER, new ItemRef("doc", "3")).status()).isEqualTo(Status.FAILED);
        verify(store).delete(e1);
        verify(store, never()).delete(e2);
    }

    @Test
    void purgeExpiredHandlesLockedMissingBlockedAndFailure() {
        TrashEntryStore store = mock(TrashEntryStore.class);
        UUID e1 = UUID.randomUUID();
        UUID e2 = UUID.randomUUID();
        UUID e3 = UUID.randomUUID();
        UUID e4 = UUID.randomUUID();
        Instant cutoff = DELETED_AT.plusSeconds(100);

        when(store.lockExpired(e1, cutoff, Optional.empty())).thenReturn(Optional.empty());
        when(store.lockExpired(e2, cutoff, Optional.empty()))
                .thenReturn(Optional.of(new LockedEntry("doc", "2", OWNER)));
        when(store.lockExpired(e3, cutoff, Optional.empty()))
                .thenReturn(Optional.of(new LockedEntry("doc", "3", OWNER)));
        when(store.lockExpired(e4, cutoff, Optional.empty())).thenThrow(new RuntimeException("db error"));

        TrashProvider doc = customProvider("doc", 10, ref -> new RestoreOutcome.Restored(), ref -> switch (ref.itemId()) {
            case "2" -> new PurgeOutcome.Purged();
            default -> new PurgeOutcome.Blocked("in.use");
        });

        TrashItemActions actions = new TrashItemActions(store, new TrashProviders(List.of(doc)),
                mock(PlatformTransactionManager.class));

        assertThat(actions.purgeExpired(doc, e1, cutoff, Optional.empty())).isEqualTo(Result.of(Status.NOT_FOUND));
        assertThat(actions.purgeExpired(doc, e2, cutoff, Optional.empty())).isEqualTo(Result.of(Status.SUCCEEDED));
        assertThat(actions.purgeExpired(doc, e3, cutoff, Optional.empty()))
                .isEqualTo(new Result(Status.BLOCKED, "in.use", null));
        assertThat(actions.purgeExpired(doc, e4, cutoff, Optional.empty()).status()).isEqualTo(Status.FAILED);
        verify(store).delete(e2);
    }

    @Test
    void emptyCountsOutcomesInSingleChunk() {
        TrashEntryStore store = mock(TrashEntryStore.class);
        UUID e1 = UUID.randomUUID();
        UUID e2 = UUID.randomUUID();
        UUID e3 = UUID.randomUUID();
        UUID e4 = UUID.randomUUID();

        when(store.ownedByRankAfter(eq(OWNER), any(), eq(Optional.empty()), eq(100))).thenReturn(List.of(
                new OwnedEntry(e1, "doc", "1", 10, DELETED_AT),
                new OwnedEntry(e2, "doc", "2", 10, DELETED_AT),
                new OwnedEntry(e3, "doc", "3", 10, DELETED_AT),
                new OwnedEntry(e4, "doc", "4", 10, DELETED_AT)));
        when(store.lockOwned("doc", "1", OWNER)).thenReturn(Optional.of(e1));
        when(store.lockOwned("doc", "2", OWNER)).thenReturn(Optional.of(e2));
        when(store.lockOwned("doc", "3", OWNER)).thenReturn(Optional.of(e3));
        when(store.lockOwned("doc", "4", OWNER)).thenReturn(Optional.empty());
        when(store.countOwned(eq(OWNER), any())).thenReturn(2L);

        TrashProvider doc = customProvider("doc", 10, ref -> new RestoreOutcome.Restored(), ref -> switch (ref.itemId()) {
            case "1" -> new PurgeOutcome.Purged();
            case "2" -> new PurgeOutcome.Blocked("in.use");
            default -> throw new RuntimeException("boom");
        });

        TrashItemActions actions = new TrashItemActions(store, new TrashProviders(List.of(doc)),
                mock(PlatformTransactionManager.class));

        EmptyResult result = actions.empty(OWNER, Optional.empty());
        assertThat(result.purged()).isEqualTo(1);
        assertThat(result.blocked()).isEqualTo(1);
        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.remaining()).isEqualTo(2);
        assertThat(result.next()).isEmpty();
    }

    @Test
    void emptyStopsAt500AndReturnsNextOnlyWhenMoreRemain() {
        TrashEntryStore store = mock(TrashEntryStore.class);
        List<OwnedEntry> fullChunk = IntStream.range(0, 100)
                .mapToObj(i -> new OwnedEntry(UUID.randomUUID(), "doc", "i" + i, 10, DELETED_AT.plusSeconds(i)))
                .toList();

        when(store.ownedByRankAfter(eq(OWNER), any(), any(), eq(100))).thenReturn(fullChunk);
        when(store.ownedByRankAfter(eq(OWNER), any(), any(), eq(1)))
                .thenReturn(List.of(new OwnedEntry(UUID.randomUUID(), "doc", "more", 10, DELETED_AT)))
                .thenReturn(List.of());
        when(store.lockOwned(eq("doc"), anyString(), eq(OWNER))).thenReturn(Optional.of(UUID.randomUUID()));
        when(store.countOwned(eq(OWNER), any())).thenReturn(1L, 0L);

        TrashItemActions actions = new TrashItemActions(store, new TrashProviders(List.of(provider("doc", 10))),
                mock(PlatformTransactionManager.class));

        EmptyResult withMore = actions.empty(OWNER, Optional.empty());
        assertThat(withMore.purged()).isEqualTo(500);
        assertThat(withMore.next()).contains(fullChunk.getLast().position());

        EmptyResult atExactEnd = actions.empty(OWNER, Optional.empty());
        assertThat(atExactEnd.purged()).isEqualTo(500);
        assertThat(atExactEnd.next()).isEmpty();
    }

    private TrashItemActions actions(TrashProvider... providers) {
        TrashEntryStore store = mock(TrashEntryStore.class);
        when(store.lockOwned(anyString(), anyString(), eq(OWNER))).thenReturn(Optional.of(UUID.randomUUID()));
        return new TrashItemActions(store, new TrashProviders(List.of(providers)),
                mock(PlatformTransactionManager.class));
    }

    private TrashProvider provider(String type, int rank) {
        return customProvider(type, rank, ref -> new RestoreOutcome.Restored(), ref -> {
            purgeCalls.add(type + ":" + ref.itemId());
            return new PurgeOutcome.Purged();
        });
    }

    private static TrashProvider customProvider(String type, int rank,
            Function<TrashItemRef, RestoreOutcome> onRestore,
            Function<TrashItemRef, PurgeOutcome> onPurge) {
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
                return false;
            }

            @Override
            public RestoreOutcome restore(TrashItemRef item) {
                return onRestore.apply(item);
            }

            @Override
            public PurgeOutcome purge(TrashItemRef item) {
                return onPurge.apply(item);
            }
        };
    }
}
