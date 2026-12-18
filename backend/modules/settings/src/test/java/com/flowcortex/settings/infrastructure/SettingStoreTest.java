package com.flowcortex.settings.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.infrastructure.SettingStore.StoredChange;
import com.flowcortex.settings.infrastructure.SettingStore.StoredSetting;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

class SettingStoreTest {

    private JdbcTemplate jdbc;
    private SettingStore store;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        store = new SettingStore(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findAndLockAndWriteOperationsDelegateToJdbc() throws SQLException {
        UUID actor = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("value")).thenReturn("true");
        when(rs.getObject("updated_by", UUID.class)).thenReturn(actor);
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(now));

        when(jdbc.query(anyString(), any(RowMapper.class), eq("site.flag")))
                .thenAnswer(inv -> List.of(((RowMapper<StoredSetting>) inv.getArgument(1)).mapRow(rs, 0)))
                .thenReturn(List.of());

        assertThat(store.find("site.flag")).contains(new StoredSetting("true", actor, now));
        assertThat(store.find("site.flag")).isEmpty();

        when(jdbc.query(anyString(), any(ResultSetExtractor.class), eq("site.flag")))
                .thenAnswer(inv -> {
                    ((ResultSetExtractor<Object>) inv.getArgument(1)).extractData(rs);
                    return null;
                });
        store.lockKey("site.flag");

        store.upsert("site.flag", "true", actor, now);
        store.delete("site.flag");
        store.insertChange(UUID.randomUUID(), "site.flag", "false", "true", actor, now, "reason");

        verify(jdbc).update(anyString(), eq("site.flag"), eq("true"), eq(actor), any(Timestamp.class));
        verify(jdbc).update(anyString(), eq("site.flag"));
        verify(jdbc).update(anyString(), any(UUID.class), eq("site.flag"), eq("false"), eq("true"),
                eq(actor), any(Timestamp.class), eq("reason"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void historyAndCountsMapRowsAndArrays() throws SQLException {
        UUID id = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        ResultSet changeRs = mock(ResultSet.class);
        when(changeRs.getObject("id", UUID.class)).thenReturn(id);
        when(changeRs.getString("key")).thenReturn("site.flag");
        when(changeRs.getString("previous_value")).thenReturn("false");
        when(changeRs.getString("new_value")).thenReturn("true");
        when(changeRs.getObject("changed_by", UUID.class)).thenReturn(actor);
        when(changeRs.getString("reason")).thenReturn("toggle");
        when(changeRs.getTimestamp("changed_at")).thenReturn(Timestamp.from(now));

        when(jdbc.query(anyString(), any(RowMapper.class), eq("site.flag"), eq(10), eq(0L)))
                .thenAnswer(inv -> List.of(((RowMapper<StoredChange>) inv.getArgument(1)).mapRow(changeRs, 0)));

        List<StoredChange> list = store.history("site.flag", 0, 10);
        assertThat(list).containsExactly(new StoredChange(id, "site.flag", "false", "true", actor, "toggle", now));

        when(jdbc.queryForObject(anyString(), eq(Long.class), eq("site.flag")))
                .thenReturn(5L)
                .thenReturn(null);
        assertThat(store.countHistory("site.flag")).isEqualTo(5L);
        assertThat(store.countHistory("site.flag")).isZero();

        PreparedStatement ps = mock(PreparedStatement.class);
        Connection conn = mock(Connection.class);
        Array sqlArray = mock(Array.class);
        when(ps.getConnection()).thenReturn(conn);
        when(conn.createArrayOf(eq("text"), any(Object[].class))).thenReturn(sqlArray);

        when(jdbc.query(anyString(), any(PreparedStatementSetter.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    inv.getArgument(1, PreparedStatementSetter.class).setValues(ps);
                    return List.of(inv.getArgument(2, RowMapper.class).mapRow(changeRs, 0));
                });

        assertThat(store.historyForKeys(List.of("site.flag"), 1, 5)).hasSize(1);
        verify(ps).setArray(1, sqlArray);
        verify(ps).setInt(2, 5);
        verify(ps).setLong(3, 5L);

        ResultSet countRs = mock(ResultSet.class);
        when(countRs.next()).thenReturn(true, false);
        when(countRs.getLong(1)).thenReturn(9L);
        when(jdbc.query(anyString(), any(PreparedStatementSetter.class), any(ResultSetExtractor.class)))
                .thenAnswer(inv -> {
                    inv.getArgument(1, PreparedStatementSetter.class).setValues(ps);
                    return inv.getArgument(2, ResultSetExtractor.class).extractData(countRs);
                })
                .thenAnswer(inv -> inv.getArgument(2, ResultSetExtractor.class).extractData(countRs))
                .thenReturn(null);

        assertThat(store.countHistoryForKeys(List.of("site.flag"))).isEqualTo(9L);
        assertThat(store.countHistoryForKeys(List.of("site.flag"))).isZero();
        assertThat(store.countHistoryForKeys(List.of("site.flag"))).isZero();
    }
}
