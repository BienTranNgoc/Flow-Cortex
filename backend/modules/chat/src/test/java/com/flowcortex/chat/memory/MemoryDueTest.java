package com.flowcortex.chat.memory;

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
import com.flowcortex.chat.memory.MemoryDue.Claimed;
import com.flowcortex.chat.memory.PassBatch.Row;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

class MemoryDueTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ChatMemorySwitch memorySwitch = mock(ChatMemorySwitch.class);
    private final ChatMemoryProperties props = new ChatMemoryProperties(true, Duration.ofMinutes(5),
            Duration.ofMinutes(5), Duration.ofSeconds(30), 2, 100, 50);
    private final MemoryDue due = new MemoryDue(jdbc, memorySwitch, props);

    private final UUID conversationId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();

    @Test
    void turnEndedHandlesMarkDueSkipPastAndNothing() {
        when(memorySwitch.enabled()).thenReturn(true);
        due.turnEnded(conversationId, "done", NOW);
        verify(jdbc).update(anyString(), eq(Timestamp.from(NOW.plus(props.debounce()))), eq(conversationId));

        due.turnEnded(conversationId, "failed", NOW);
        verify(jdbc, never()).update(anyString(), eq(conversationId));

        when(memorySwitch.enabled()).thenReturn(false);
        due.turnEnded(conversationId, "stopped", NOW);
        verify(jdbc).update(anyString(), eq(conversationId));
    }

    @Test
    void aTurnOfAMemberWhoSwitchedRememberingOffIsSkippedPast() {
        when(memorySwitch.enabled()).thenReturn(true);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(conversationId))).thenReturn(true);

        due.turnEnded(conversationId, "done", NOW);

        verify(jdbc).update(anyString(), eq(conversationId));
        verify(jdbc, never()).update(anyString(), any(Timestamp.class), eq(conversationId));
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimAndRowsAfterMapRows() throws Exception {
        ResultSet claimRs = mock(ResultSet.class);
        when(claimRs.getObject("id", UUID.class)).thenReturn(conversationId);
        when(claimRs.getObject("owner_id", UUID.class)).thenReturn(ownerId);
        when(claimRs.getInt("memory_through_seq")).thenReturn(4);

        Timestamp at = Timestamp.from(NOW);
        Timestamp leaseUntil = Timestamp.from(NOW.plus(props.lease()));
        when(jdbc.query(anyString(), any(RowMapper.class), eq(leaseUntil), eq(at), eq(at), eq(10))).thenAnswer(inv -> {
            RowMapper<Claimed> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(claimRs, 0));
        });

        assertThat(due.claim(NOW, 10)).containsExactly(new Claimed(conversationId, ownerId, 4));

        ResultSet rowRs = mock(ResultSet.class);
        when(rowRs.getInt("seq")).thenReturn(5);
        when(rowRs.getString("role")).thenReturn("user");
        when(rowRs.getString("kind")).thenReturn("text");
        when(rowRs.getString("status")).thenReturn("done");
        when(rowRs.getString("body")).thenReturn("hello");
        when(rowRs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(conversationId), eq(4))).thenAnswer(inv -> {
            RowMapper<Row> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rowRs, 0));
        });

        assertThat(due.rowsAfter(conversationId, 4))
                .containsExactly(new Row(5, "user", "text", "done", "hello", false, NOW));
    }

    @Test
    @SuppressWarnings("unchecked")
    void cursorOfReturnsIntegerWhenPresentAndNullWhenAbsent() throws Exception {
        ResultSet present = mock(ResultSet.class);
        when(present.next()).thenReturn(true);
        when(present.getInt(1)).thenReturn(7);

        ResultSet absent = mock(ResultSet.class);
        when(absent.next()).thenReturn(false);

        when(jdbc.query(anyString(), any(ResultSetExtractor.class), eq(conversationId)))
                .thenAnswer(inv -> ((ResultSetExtractor<Integer>) inv.getArgument(1)).extractData(present))
                .thenAnswer(inv -> ((ResultSetExtractor<Integer>) inv.getArgument(1)).extractData(absent));

        assertThat(due.cursorOf(conversationId)).isEqualTo(7);
        assertThat(due.cursorOf(conversationId)).isNull();
    }

    @Test
    void finishClearAndReleaseLeaseInvokeUpdates() {
        when(jdbc.update(anyString(), eq(10), eq(true), eq(Timestamp.from(NOW)), eq(10),
                eq(Timestamp.from(NOW.plus(props.debounce()))), eq(conversationId), eq(4))).thenReturn(1);
        assertThat(due.finish(conversationId, 4, 10, true, NOW)).isEqualTo(1);

        due.clear(conversationId, 4);
        verify(jdbc).update(anyString(), eq(conversationId), eq(4));

        due.releaseLease(conversationId);
        verify(jdbc).update(anyString(), eq(conversationId));
    }
}
