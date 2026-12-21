package com.flowcortex.asset.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.domain.RegistrationRow;
import com.flowcortex.asset.domain.RegistrationStatus;
import com.flowcortex.asset.domain.RetryPlan;
import com.flowcortex.asset.domain.SourceType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class AssetRegistrationStoreTest {

    private static final Instant NOW = Instant.parse("2026-11-11T10:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final AssetRegistrationStore store = new AssetRegistrationStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void upsertPendingClaimClaimDueAndSourceTypeParsing() throws SQLException {
        UUID rowId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID lease = UUID.randomUUID();

        store.upsertPending(SourceType.RUN_OUTPUTS, sourceId, ownerId);
        verify(jdbc).update(anyString(), any(MapSqlParameterSource.class));

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(rowId);
        when(rs.getString("source_type")).thenReturn("run_inputs");
        when(rs.getObject("source_id", UUID.class)).thenReturn(sourceId);
        when(rs.getObject("owner_id", UUID.class)).thenReturn(ownerId);
        when(rs.getString("status")).thenReturn("pending");
        when(rs.getInt("attempts")).thenReturn(2);
        when(rs.getObject("lease_token", UUID.class)).thenReturn(lease);

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<RegistrationRow> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        RegistrationRow expected = new RegistrationRow(rowId, SourceType.RUN_INPUTS, sourceId, ownerId,
                RegistrationStatus.PENDING, 2, lease);
        assertThat(store.claim(SourceType.RUN_INPUTS, sourceId)).contains(expected);
        assertThat(store.claimDue(20)).containsExactly(expected);

        assertThat(SourceType.fromColumn("run_outputs")).isEqualTo(SourceType.RUN_OUTPUTS);
        assertThatThrownBy(() -> SourceType.fromColumn("bogus")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void releaseFinishRetryAndCleanupCoverAllBranches() {
        assertThat(store.release(List.of())).isZero();
        verifyNoInteractions(jdbc);

        RegistrationRow firstAttempt = new RegistrationRow(UUID.randomUUID(), SourceType.RUN_OUTPUTS, UUID.randomUUID(),
                UUID.randomUUID(), RegistrationStatus.PENDING, 0, UUID.randomUUID());
        RegistrationRow finalAttempt = new RegistrationRow(UUID.randomUUID(), SourceType.RUN_OUTPUTS, UUID.randomUUID(),
                UUID.randomUUID(), RegistrationStatus.PENDING, RetryPlan.MAX_ATTEMPTS - 1, UUID.randomUUID());

        when(jdbc.update(anyString(), any(MapSqlParameterSource.class)))
                .thenReturn(1)
                .thenReturn(1)
                .thenReturn(0)
                .thenReturn(1)
                .thenReturn(0)
                .thenReturn(5);

        assertThat(store.release(List.of(firstAttempt))).isEqualTo(1);
        assertThat(store.finish(firstAttempt, RegistrationStatus.DONE)).isTrue();
        assertThat(store.finish(firstAttempt, RegistrationStatus.SKIPPED)).isFalse();
        assertThatThrownBy(() -> store.finish(firstAttempt, RegistrationStatus.PENDING))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.finish(firstAttempt, RegistrationStatus.STUCK))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(store.retry(firstAttempt, "store_unavailable")).isTrue();
        assertThat(store.retry(finalAttempt, "insert_failed")).isFalse();
        assertThat(store.cleanup(100)).isEqualTo(5);
    }
}
