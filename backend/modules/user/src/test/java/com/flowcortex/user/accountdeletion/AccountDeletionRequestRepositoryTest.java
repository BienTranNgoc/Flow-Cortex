package com.flowcortex.user.accountdeletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.accountdeletion.AccountDeletionRequest.State;
import com.flowcortex.user.accountdeletion.AccountDeletionRequestRepository.Projection;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class AccountDeletionRequestRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AccountDeletionRequestRepository repo = new AccountDeletionRequestRepository(jdbc);
    private final UUID userId = UUID.randomUUID();

    @Test
    @SuppressWarnings("unchecked")
    void findPendingMapsRowAndHandlesStateOf() {
        UUID reqId = UUID.randomUUID();
        Instant reqAt = Instant.parse("2026-01-01T00:00:00Z");
        Instant schedAt = Instant.parse("2026-01-31T00:00:00Z");

        when(jdbc.query(anyString(), any(RowMapper.class), eq(userId))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("id", UUID.class)).thenReturn(reqId);
            when(rs.getObject("user_id", UUID.class)).thenReturn(userId);
            when(rs.getString("state")).thenReturn("pending");
            when(rs.getTimestamp("requested_at")).thenReturn(Timestamp.from(reqAt));
            when(rs.getTimestamp("scheduled_at")).thenReturn(Timestamp.from(schedAt));
            when(rs.getTimestamp("cancelled_at")).thenReturn(null);
            return List.of(mapper.mapRow(rs, 0));
        });

        AccountDeletionRequest found = repo.findPending(userId).orElseThrow();
        assertThat(found.id()).isEqualTo(reqId);
        assertThat(found.state()).isEqualTo(State.PENDING);
        assertThat(found.cancelledAt()).isNull();
        assertThat(State.of("cancelled")).isEqualTo(State.CANCELLED);
        assertThat(State.CANCELLED.value()).isEqualTo("cancelled");
        assertThatThrownBy(() -> State.of("bogus")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void projectionMapsNullableTimestamps() {
        Instant reqAt = Instant.parse("2026-01-01T00:00:00Z");
        when(jdbc.query(anyString(), any(RowMapper.class), eq(userId))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getTimestamp("deletion_requested_at")).thenReturn(Timestamp.from(reqAt));
            when(rs.getTimestamp("deletion_scheduled_at")).thenReturn(null);
            return List.of(mapper.mapRow(rs, 0));
        });

        Projection proj = repo.projection(userId).orElseThrow();
        assertThat(proj.requestedAt()).isEqualTo(reqAt);
        assertThat(proj.scheduledAt()).isNull();
    }

    @Test
    void writeMethodsDelegateToJdbc() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        Instant sched = Instant.parse("2026-01-31T00:00:00Z");

        repo.insertPending(id, userId, now, sched);
        verify(jdbc).update(anyString(), eq(id), eq(userId), eq(Timestamp.from(now)),
                eq(Timestamp.from(sched)), eq(Timestamp.from(now)));

        when(jdbc.update(anyString(), eq(Timestamp.from(now)), eq(userId), eq(Timestamp.from(now)))).thenReturn(1);
        assertThat(repo.cancelPending(userId, now)).isEqualTo(1);

        when(jdbc.update(anyString(), eq(Timestamp.from(now)), eq(Timestamp.from(sched)), eq(userId))).thenReturn(1);
        assertThat(repo.setProjection(userId, now, sched)).isEqualTo(1);

        when(jdbc.update(anyString(), eq(userId))).thenReturn(1);
        assertThat(repo.clearProjection(userId)).isEqualTo(1);
    }
}
