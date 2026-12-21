package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.support.web.SupportProblemException;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class IdempotencyGuardTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final IdempotencyGuard guard = new IdempotencyGuard(jdbc);

    @Test
    void keyHandlesAbsentBlankValidAndInvalidHeaders() {
        UUID id = UUID.randomUUID();

        assertThat(IdempotencyGuard.key(null)).isEmpty();
        assertThat(IdempotencyGuard.key("   ")).isEmpty();
        assertThat(IdempotencyGuard.key(" " + id + " ")).contains(id.toString());
        assertThatThrownBy(() -> IdempotencyGuard.key("not-a-uuid"))
                .isInstanceOfSatisfying(SupportProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.code()).isEqualTo("validation-failed");
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void findReturnsStoredResultOrRefusesReuseForDifferentKindOrTarget() throws Exception {
        UUID actor = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        UUID result = UUID.randomUUID();

        ResultSet requestRs = storedRs("request", null, result);
        ResultSet replyRs = storedRs("reply", target, result);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of())
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(requestRs, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(requestRs, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(replyRs, 0)));

        assertThat(guard.find(actor, "k", "request", null, NOW)).isEmpty();
        assertThat(guard.find(actor, "k", "request", null, NOW)).contains(result);

        assertThatThrownBy(() -> guard.find(actor, "k", "reply", target, NOW))
                .isInstanceOfSatisfying(SupportProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.code()).isEqualTo("idempotency-key-reused");
                });

        assertThatThrownBy(() -> guard.find(actor, "k", "reply", UUID.randomUUID(), NOW))
                .isInstanceOfSatisfying(SupportProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.code()).isEqualTo("idempotency-key-reused");
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimReturnsEmptyOnWinAndStoredResultOnConflict() throws Exception {
        UUID actor = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        UUID result = UUID.randomUUID();
        UUID existing = UUID.randomUUID();

        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(0, 1, 0, 0);
        ResultSet rs = storedRs("reply", target, existing);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(rs, 0)));

        assertThat(guard.claim(actor, "k", "reply", target, result, NOW)).isEmpty();
        assertThat(guard.claim(actor, "k", "reply", target, result, NOW)).contains(existing);
    }

    @Test
    void purgeOlderThanDeletesExpiredKeys() {
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(4);

        assertThat(guard.purgeOlderThan(NOW)).isEqualTo(4);
    }

    private static ResultSet storedRs(String kind, UUID targetId, UUID resultId) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("kind")).thenReturn(kind);
        when(rs.getObject("target_id", UUID.class)).thenReturn(targetId);
        when(rs.getObject("result_id", UUID.class)).thenReturn(resultId);
        return rs;
    }
}
