package com.flowcortex.entity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.infrastructure.EntityVersionStore.VersionRow;
import com.flowcortex.entity.infrastructure.EntityVersionStore.VersionSummary;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class EntityVersionStoreTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final EntityVersionStore store = new EntityVersionStore(jdbc);
    private final UUID entityId = UUID.randomUUID();

    @Test
    @SuppressWarnings("unchecked")
    void pageMapsSummariesAndChangesJson() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("version")).thenReturn(3);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getString("changes")).thenReturn(
                "[{\"code\":\"tagsChanged\",\"added\":[\"Sale\"],\"removed\":[\"Old\"]},"
                        + "{\"code\":\"restored\",\"from\":1,\"added\":\"not-a-list\"}]");
        when(rs.getInt("used_in_runs")).thenReturn(4);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<VersionSummary>) inv.getArgument(2)).mapRow(rs, 0)));

        List<VersionSummary> summaries = store.page(entityId, 0, 10);

        assertThat(summaries).hasSize(1);
        VersionSummary summary = summaries.getFirst();
        assertThat(summary.version()).isEqualTo(3);
        assertThat(summary.usedInRuns()).isEqualTo(4);
        assertThat(summary.changes()).hasSize(2);
        assertThat(summary.changes().get(0).added()).containsExactly("Sale");
        assertThat(summary.changes().get(0).removed()).containsExactly("Old");
        assertThat(summary.changes().get(0).from()).isNull();
        assertThat(summary.changes().get(1).from()).isEqualTo(1);
        assertThat(summary.changes().get(1).added()).isEmpty();
    }

    @Test
    void countReturnsTotalOrZeroWhenNull() {
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(5L).thenReturn(null);

        assertThat(store.count(entityId)).isEqualTo(5L);
        assertThat(store.count(entityId)).isEqualTo(0L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findMapsSnapshotWithAndWithoutPartsAndEmptyResult() throws SQLException {
        UUID assetId = UUID.randomUUID();
        ResultSet withParts = mock(ResultSet.class);
        when(withParts.getInt("version")).thenReturn(2);
        when(withParts.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(withParts.getString("snapshot")).thenReturn("{\"name\":\"Nodi\",\"handle\":\"nodi\",\"fields\":{},"
                + "\"categoryLabel\":\"Drinks\",\"tags\":[\"Sale\"],"
                + "\"parts\":[{\"assetId\":\"" + assetId + "\",\"role\":\"logo\",\"label\":\"Main\",\"sort\":0}]}");

        ResultSet nullParts = mock(ResultSet.class);
        when(nullParts.getInt("version")).thenReturn(1);
        when(nullParts.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(nullParts.getString("snapshot")).thenReturn("{\"name\":\"Nodi\",\"handle\":\"nodi\",\"fields\":{},"
                + "\"categoryLabel\":null,\"tags\":[],\"parts\":null}");

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<VersionRow>) inv.getArgument(2)).mapRow(withParts, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<VersionRow>) inv.getArgument(2)).mapRow(nullParts, 0)))
                .thenReturn(List.of());

        Optional<VersionRow> v2 = store.find(entityId, 2);
        Optional<VersionRow> v1 = store.find(entityId, 1);
        Optional<VersionRow> missing = store.find(entityId, 99);

        assertThat(v2).isPresent();
        assertThat(v2.get().snapshot().parts()).hasSize(1);
        assertThat(v2.get().snapshot().parts().getFirst().assetId()).isEqualTo(assetId);
        assertThat(v1).isPresent();
        assertThat(v1.get().snapshot().parts()).isEmpty();
        assertThat(missing).isEmpty();
    }
}
