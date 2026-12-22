package com.flowcortex.chat.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.memory.MemoryFactStore.Applied;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import com.flowcortex.chat.memory.Verdict.Op;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class MemoryFactStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final MemoryFactStore store = new MemoryFactStore(jdbc, txManager);

    private final UUID owner = UUID.randomUUID();
    private final UUID factId = UUID.randomUUID();

    @Test
    void lockMemberRequiresActiveTransactionAndAcquiresAdvisoryLockInsideOne() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
        assertThatThrownBy(() -> store.lockMember(owner))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("surrounding transaction");

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(1);
            handler.processRow(mock(ResultSet.class));
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), eq(owner.toString()));

        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            store.lockMember(owner);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verify(jdbc).query(anyString(), any(RowCallbackHandler.class), eq(owner.toString()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void newestAndAllMapFacts() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(factId);
        when(rs.getString("fact_key")).thenReturn("brand");
        when(rs.getString("label")).thenReturn("Brand");
        when(rs.getString("value")).thenReturn("Acme");
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getString("topic")).thenReturn("brand");
        when(rs.getString("source")).thenReturn("member");

        when(jdbc.query(anyString(), any(RowMapper.class), eq(owner), eq(5))).thenAnswer(inv -> {
            RowMapper<Fact> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        when(jdbc.query(anyString(), any(RowMapper.class), eq(owner))).thenAnswer(inv -> {
            RowMapper<Fact> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        Fact expected = new Fact(factId, "brand", "Brand", "Acme", NOW, MemoryTopic.BRAND, "member");
        assertThat(store.newest(owner, 5)).containsExactly(expected);
        assertThat(store.all(owner)).containsExactly(expected);
    }

    @Test
    void applyAddsReplacesDeletesAndDropsANewKeyAtTheCap() {
        Fact kept = learned("kept", MemoryTopic.OTHER);
        Fact gone = learned("gone", MemoryTopic.OTHER);
        holds(kept, gone);
        when(jdbc.update(anyString(), eq(gone.id()))).thenReturn(1);

        Applied applied = store.apply(owner, List.of(new Verdict(Op.ADD, "kept", "L", "V", MemoryTopic.BRAND),
                new Verdict(Op.ADD, "new", "L1", "V1"), new Verdict(Op.ADD, "over", "L2", "V2"),
                new Verdict(Op.UPDATE, "missing", "L3", "V3"), new Verdict(Op.DELETE, "gone", null, null),
                new Verdict(Op.DELETE, "missing", null, null)), List.of(kept, gone), NOW, 3);

        assertThat(applied).isEqualTo(new Applied(1, 1, 1, 1));
        verify(jdbc).update(anyString(), eq("brand"), eq("L"), eq("V"), eq("learned"), eq(kept.id()));
        verify(jdbc).update(anyString(), any(UUID.class), eq(owner), eq("new"), eq("L1"), eq("V1"), eq("other"),
                eq("learned"));
    }

    @Test
    void aLearnedChangeKeepsTheOldTextAsAVersionAndTheTopicTheFactAlreadyHas() {
        Fact tone = learned("tone", MemoryTopic.STYLE);
        holds(tone);

        store.apply(owner, List.of(new Verdict(Op.UPDATE, "tone", "Label", "new", MemoryTopic.WORK)), List.of(tone),
                NOW, 9);
        verify(jdbc).update(contains("INSERT INTO chat_memory_fact_version"), eq(tone.id()));
        verify(jdbc).update(anyString(), eq("style"), eq("Label"), eq("new"), eq("learned"), eq(tone.id()));

        store.apply(owner, List.of(new Verdict(Op.UPDATE, "tone", "Label", "Value")), List.of(tone), NOW, 9);
        verify(jdbc, times(1)).update(contains("INSERT INTO chat_memory_fact_version"), eq(tone.id()));
    }

    @Test
    void aFactTheMemberRewroteAfterThePassReadItIsLeftAlone() {
        UUID id = UUID.randomUUID();
        Fact shown = new Fact(id, "tone", "Label", "old", NOW);
        Fact edited = new Fact(id, "tone", "Label", "mine", NOW.plusSeconds(5), MemoryTopic.STYLE, "member");
        List<Verdict> verdicts = List.of(new Verdict(Op.UPDATE, "tone", "Label", "stale"),
                new Verdict(Op.DELETE, "tone", null, null));
        holds(edited);

        Instant later = NOW.plusSeconds(9);
        assertThat(store.apply(owner, verdicts, List.of(shown), later, 9)).isEqualTo(new Applied(0, 0, 0, 0));
        assertThat(store.apply(owner, verdicts.subList(0, 1), List.of(edited), later, 9))
                .isEqualTo(new Applied(0, 1, 0, 0));
    }

    @Test
    void onlyAMessageNewerThanTheMembersLastEditChangesOrDeletesTheFact() throws Exception {
        // The present text is learned: the edit it replaced is known from its version only.
        Fact tone = learned("tone", MemoryTopic.STYLE);
        holds(tone);
        editedAt(tone.id(), NOW);
        List<Verdict> update = List.of(new Verdict(Op.UPDATE, "tone", "Label", "other"));
        List<Verdict> delete = List.of(new Verdict(Op.DELETE, "tone", null, null));

        assertThat(store.apply(owner, update, List.of(tone), NOW, 9)).isEqualTo(new Applied(0, 0, 0, 0));
        assertThat(store.apply(owner, delete, List.of(tone), NOW.minusSeconds(1), 9))
                .isEqualTo(new Applied(0, 0, 0, 0));
        assertThat(store.apply(owner, update, List.of(tone), NOW.plusMillis(1), 9))
                .isEqualTo(new Applied(0, 1, 0, 0));
    }

    @Test
    void aVerdictThatRepeatsTheMembersOwnTextLeavesTheFactTheirs() {
        Fact mine = new Fact(factId, "tone", "Label", "mine", NOW, MemoryTopic.STYLE, "member");
        holds(mine);

        assertThat(store.apply(owner, List.of(new Verdict(Op.UPDATE, "tone", "Label", "mine")), List.of(mine),
                NOW.plusSeconds(1), 9)).isEqualTo(new Applied(0, 0, 0, 0));
    }

    private void editedAt(UUID id, Instant at) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getTimestamp("edited_at")).thenReturn(Timestamp.from(at));
        doAnswer(inv -> {
            inv.getArgument(1, RowCallbackHandler.class).processRow(rs);
            return null;
        }).when(jdbc).query(contains("edited_at"), any(RowCallbackHandler.class), eq(owner));
    }

    private static Fact learned(String key, MemoryTopic topic) {
        return new Fact(UUID.randomUUID(), key, "Label", "Value", NOW, topic, "learned");
    }

    @SuppressWarnings("unchecked")
    private void holds(Fact... facts) {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(owner))).thenReturn(List.of(facts));
    }

    @Test
    void deleteOneRollsBackWhenMissingAndForgetsPastWhenDeleted() {
        SimpleTransactionStatus statusMiss = new SimpleTransactionStatus();
        SimpleTransactionStatus statusHit = new SimpleTransactionStatus();
        when(txManager.getTransaction(any())).thenReturn(statusMiss, statusHit);
        when(jdbc.update(anyString(), eq(factId), eq(owner))).thenReturn(0, 1);

        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(store.deleteOne(owner, factId)).isFalse();
            assertThat(statusMiss.isRollbackOnly()).isTrue();
            verify(jdbc, never()).update(anyString(), eq(owner));

            assertThat(store.deleteOne(owner, factId)).isTrue();
            assertThat(statusHit.isRollbackOnly()).isFalse();
            verify(jdbc).update(anyString(), eq(owner));
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void deleteAllDeletesAllFactsAndForgetsPast() {
        TransactionStatus status = new SimpleTransactionStatus();
        when(txManager.getTransaction(any())).thenReturn(status);
        when(jdbc.update(anyString(), eq(owner))).thenReturn(3, 2);

        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(store.deleteAll(owner)).isEqualTo(3);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verify(jdbc, org.mockito.Mockito.times(2)).update(anyString(), eq(owner));
    }
}
