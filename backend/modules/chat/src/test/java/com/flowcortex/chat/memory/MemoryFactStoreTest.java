package com.flowcortex.chat.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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

        when(jdbc.query(anyString(), any(RowMapper.class), eq(owner), eq(5))).thenAnswer(inv -> {
            RowMapper<Fact> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        when(jdbc.query(anyString(), any(RowMapper.class), eq(owner))).thenAnswer(inv -> {
            RowMapper<Fact> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        Fact expected = new Fact(factId, "brand", "Brand", "Acme", NOW);
        assertThat(store.newest(owner, 5)).containsExactly(expected);
        assertThat(store.all(owner)).containsExactly(expected);
    }

    @Test
    void applyHandlesDeleteUpdateCapEnforcementAndUpsertInsertOrReplace() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(owner))).thenReturn(1);

        Verdict addNew = new Verdict(Op.ADD, "k1", "L1", "V1");
        Verdict addReplace = new Verdict(Op.ADD, "k2", "L2", "V2");
        Verdict addAtCapReplace = new Verdict(Op.ADD, "k3", "L3", "V3");
        Verdict addAtCapDrop = new Verdict(Op.ADD, "k4", "L4", "V4");
        Verdict updateHit = new Verdict(Op.UPDATE, "k5", "L5", "V5");
        Verdict updateMiss = new Verdict(Op.UPDATE, "k6", "L6", "V6");
        Verdict deleteHit = new Verdict(Op.DELETE, "k7", null, null);

        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(UUID.class), eq(owner), eq("k1"), eq("L1"),
                eq("V1"))).thenReturn(Boolean.TRUE);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(UUID.class), eq(owner), eq("k2"), eq("L2"),
                eq("V2"))).thenReturn(Boolean.FALSE);
        when(jdbc.update(anyString(), eq("L3"), eq("V3"), eq(owner), eq("k3"))).thenReturn(1);
        when(jdbc.update(anyString(), eq("L4"), eq("V4"), eq(owner), eq("k4"))).thenReturn(0);
        when(jdbc.update(anyString(), eq("L5"), eq("V5"), eq(owner), eq("k5"))).thenReturn(1);
        when(jdbc.update(anyString(), eq("L6"), eq("V6"), eq(owner), eq("k6"))).thenReturn(0);
        when(jdbc.update(anyString(), eq(owner), eq("k7"))).thenReturn(1);

        Applied applied = store.apply(owner,
                List.of(addReplace, addNew, addAtCapReplace, addAtCapDrop, updateHit, updateMiss, deleteHit), 2);

        assertThat(applied).isEqualTo(new Applied(1, 3, 1, 1));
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
