package com.flowcortex.asset.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.domain.SourceType;
import com.flowcortex.asset.infrastructure.AssetTrashStore.TrashedAsset;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class AssetTrashStoreTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final AssetTrashStore store = new AssetTrashStore(jdbc);

    @Test
    void restoreLockTrashedRegistrationPendingAndDelete() throws SQLException {
        UUID id = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1).thenReturn(0);
        assertThat(store.restore(id, ownerId)).isTrue();
        assertThat(store.restore(id, ownerId)).isFalse();

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getObject("space_id", UUID.class)).thenReturn(spaceId);
        when(rs.getString("source")).thenReturn("upload");
        when(rs.getObject("run_id", UUID.class)).thenReturn(runId);
        when(rs.getString("bucket")).thenReturn("media");
        when(rs.getString("object_key")).thenReturn("k/in.png");
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<TrashedAsset> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        assertThat(store.lockTrashed(id, ownerId))
                .contains(new TrashedAsset(id, spaceId, "upload", runId, "media", "k/in.png"));

        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(Boolean.TRUE)
                .thenReturn(Boolean.FALSE);
        assertThat(store.registrationPending(runId, SourceType.RUN_INPUTS)).isTrue();
        assertThat(store.registrationPending(runId, SourceType.RUN_OUTPUTS)).isFalse();

        store.delete(id);
        verify(jdbc).update(eq("DELETE FROM space_asset WHERE id = :id"), any(MapSqlParameterSource.class));
    }
}
