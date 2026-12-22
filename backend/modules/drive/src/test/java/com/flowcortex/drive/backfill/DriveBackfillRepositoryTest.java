package com.flowcortex.drive.backfill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.backfill.DriveBackfillRepository.Record;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class DriveBackfillRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-11-10T10:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final DriveBackfillRepository repository = new DriveBackfillRepository(jdbc,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID spaceId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();

    @Test
    void recordApplyExecutesUpsertWithRunAndResultCounts() {
        repository.recordApply(spaceId, ownerId, 2, 5);

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(contains("migrated_at"), params.capture());
        assertThat(params.getValue().getValue("spaceId")).isEqualTo(spaceId);
        assertThat(params.getValue().getValue("ownerId")).isEqualTo(ownerId);
        assertThat(params.getValue().getValue("runs")).isEqualTo(2);
        assertThat(params.getValue().getValue("results")).isEqualTo(5);
        assertThat(params.getValue().getValue("now")).isEqualTo(Timestamp.from(NOW));
    }

    @Test
    void saveReconcileExecutesUpsertWithOkFlag() {
        repository.saveReconcile(spaceId, ownerId, true);

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(contains("reconciled_at"), params.capture());
        assertThat(params.getValue().getValue("ok")).isEqualTo(true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findMapsRecordWhenPresentAndReturnsEmptyOtherwise() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getTimestamp("migrated_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getInt("runs")).thenReturn(3);
        when(rs.getInt("results")).thenReturn(7);
        when(jdbc.query(contains("migrated_at IS NOT NULL"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<Record>) inv.getArgument(2)).mapRow(rs, 0)));

        Optional<Record> found = repository.find(spaceId);
        assertThat(found).contains(new Record(NOW, 3, 7));

        when(jdbc.query(contains("migrated_at IS NOT NULL"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        assertThat(repository.find(spaceId)).isEmpty();
    }
}
