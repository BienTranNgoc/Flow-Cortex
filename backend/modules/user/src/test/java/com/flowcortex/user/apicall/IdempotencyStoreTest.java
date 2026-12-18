package com.flowcortex.user.apicall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.apicall.IdempotencyDecision.State;
import com.flowcortex.user.apicall.IdempotencyStore.Entry;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class IdempotencyStoreTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final Instant T1 = Instant.parse("2026-11-15T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-11-16T10:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final IdempotencyStore store = new IdempotencyStore(jdbc);

    @SuppressWarnings("unchecked")
    @Test
    void findMapsDoneAndRunningRows() throws SQLException {
        ArgumentCaptor<RowMapper<Entry>> mapperCaptor = ArgumentCaptor.forClass(RowMapper.class);
        when(jdbc.query(anyString(), mapperCaptor.capture(), eq(USER_ID), eq("k1"))).thenReturn(List.of());

        assertThat(store.find(USER_ID, "k1")).isEmpty();

        ResultSet doneRs = mock(ResultSet.class);
        when(doneRs.getInt("http_status")).thenReturn(201);
        when(doneRs.wasNull()).thenReturn(false);
        when(doneRs.getString("fingerprint")).thenReturn("fp-1");
        when(doneRs.getString("state")).thenReturn("done");
        when(doneRs.getTimestamp("reserved_at")).thenReturn(Timestamp.from(T1));
        when(doneRs.getTimestamp("expires_at")).thenReturn(Timestamp.from(T2));
        when(doneRs.getString("content_type")).thenReturn("application/json");
        when(doneRs.getBytes("response_body")).thenReturn("{}".getBytes(StandardCharsets.UTF_8));

        Entry done = mapperCaptor.getValue().mapRow(doneRs, 0);
        assertThat(done.httpStatus()).isEqualTo(201);
        assertThat(done.row().state()).isEqualTo(State.DONE);
        assertThat(done.contentType()).isEqualTo("application/json");

        ResultSet runningRs = mock(ResultSet.class);
        when(runningRs.getInt("http_status")).thenReturn(0);
        when(runningRs.wasNull()).thenReturn(true);
        when(runningRs.getString("fingerprint")).thenReturn("fp-2");
        when(runningRs.getString("state")).thenReturn("running");
        when(runningRs.getTimestamp("reserved_at")).thenReturn(Timestamp.from(T1));
        when(runningRs.getTimestamp("expires_at")).thenReturn(Timestamp.from(T2));

        Entry running = mapperCaptor.getValue().mapRow(runningRs, 1);
        assertThat(running.httpStatus()).isNull();
        assertThat(running.row().state()).isEqualTo(State.RUNNING);
    }

    @Test
    void reserveTakeOverCompleteAndReleaseDelegateToJdbc() {
        when(jdbc.update(anyString(), eq(USER_ID), eq("k1"), eq("fp"), any(), any())).thenReturn(1, 0);
        assertThat(store.reserve(USER_ID, "k1", "fp", T1, T2)).isTrue();
        assertThat(store.reserve(USER_ID, "k1", "fp", T1, T2)).isFalse();

        when(jdbc.update(anyString(), eq("fp2"), any(), any(), eq(USER_ID), eq("k1"), any())).thenReturn(1, 0);
        assertThat(store.takeOver(USER_ID, "k1", T1, "fp2", T1.plusSeconds(5), T2)).isTrue();
        assertThat(store.takeOver(USER_ID, "k1", T1, "fp2", T1.plusSeconds(5), T2)).isFalse();

        byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
        store.complete(USER_ID, "k1", T1, 200, "text/plain", body);
        verify(jdbc).update(anyString(), eq(200), eq("text/plain"), eq(body), eq(USER_ID), eq("k1"),
                eq(Timestamp.from(T1)));

        store.release(USER_ID, "k1", T1);
        verify(jdbc).update(anyString(), eq(USER_ID), eq("k1"), eq(Timestamp.from(T1)));
    }
}
