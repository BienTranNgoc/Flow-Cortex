package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.phone.SendFacts.CountedAttempt;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class PhoneSendAttemptStoreTest {

    private static final Instant NOW = Instant.parse("2026-10-16T08:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PhoneSendAttemptStore store = new PhoneSendAttemptStore(jdbc);

    @Test
    void recordAndMarkOutcomeIssueUpdates() {
        UUID userId = UUID.randomUUID();
        UUID id = store.record(userId, "hash", "1.2.3.4", PhoneSendAttemptStore.SENT, NOW);

        assertThat(id).isNotNull();
        verify(jdbc).update(anyString(), eq(id), eq(userId), eq("hash"), eq("1.2.3.4"),
                eq(PhoneSendAttemptStore.SENT), eq(Timestamp.from(NOW)));

        store.markOutcome(id, PhoneSendAttemptStore.SMS_UNAVAILABLE);
        verify(jdbc).update(anyString(), eq(PhoneSendAttemptStore.SMS_UNAVAILABLE), eq(id));
    }

    @Test
    @SuppressWarnings("unchecked")
    void countedByUserSinceMapsRows() throws SQLException {
        UUID userId = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("phone_hash")).thenReturn("hash-1");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(userId), eq(Timestamp.from(NOW))))
                .thenAnswer(inv -> List.of(((RowMapper<CountedAttempt>) inv.getArgument(1)).mapRow(rs, 0)));

        List<CountedAttempt> result = store.countedByUserSince(userId, NOW);
        assertThat(result).containsExactly(new CountedAttempt("hash-1", NOW));
    }

    @Test
    @SuppressWarnings("unchecked")
    void sentSinceAndNthNewestSendSinceHandleResults() throws SQLException {
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq(Timestamp.from(NOW))))
                .thenReturn(42L)
                .thenReturn(null);

        assertThat(store.sentSince(NOW)).isEqualTo(42L);
        assertThat(store.sentSince(NOW)).isEqualTo(0L);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(jdbc.query(anyString(), any(RowMapper.class), eq(Timestamp.from(NOW)), eq(2)))
                .thenAnswer(inv -> List.of(((RowMapper<Instant>) inv.getArgument(1)).mapRow(rs, 0)));

        Optional<Instant> nth = store.nthNewestSendSince(NOW, 3);
        assertThat(nth).contains(NOW);
    }
}
