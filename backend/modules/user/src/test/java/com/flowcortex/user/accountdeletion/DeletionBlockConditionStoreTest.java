package com.flowcortex.user.accountdeletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.accountdeletion.DeletionBlockConditionStore.Condition;
import com.flowcortex.user.accountdeletion.DeletionBlockConditionStore.Defaults;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class DeletionBlockConditionStoreTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final DeletionBlockConditionStore store = new DeletionBlockConditionStore(jdbc);

    @Test
    void insertMissingAndUpdateDelegateToJdbc() {
        UUID actor = UUID.randomUUID();
        Instant now = Instant.parse("2026-03-01T10:00:00Z");

        store.insertMissing(List.of(new Defaults("k1", 10, "Vi", "En")));
        verify(jdbc).update(anyString(), eq("k1"), eq(10), eq("Vi"), eq("En"));

        when(jdbc.update(anyString(), eq(false), eq(5), eq("V2"), eq("E2"), eq(actor),
                eq(Timestamp.from(now)), eq("k1"))).thenReturn(1);
        assertThat(store.update("k1", false, 5, "V2", "E2", actor, now)).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findAllMapsRows() {
        UUID actor = UUID.randomUUID();
        Instant now = Instant.parse("2026-03-01T10:00:00Z");
        when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("key")).thenReturn("k1");
            when(rs.getBoolean("enabled")).thenReturn(true);
            when(rs.getInt("sort_order")).thenReturn(10);
            when(rs.getString("message_vi")).thenReturn("Vi");
            when(rs.getString("message_en")).thenReturn("En");
            when(rs.getObject("updated_by", UUID.class)).thenReturn(actor);
            when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(now));
            return List.of(mapper.mapRow(rs, 0));
        });

        List<Condition> all = store.findAll();
        assertThat(all).containsExactly(new Condition("k1", true, 10, "Vi", "En", actor, now));
    }
}
