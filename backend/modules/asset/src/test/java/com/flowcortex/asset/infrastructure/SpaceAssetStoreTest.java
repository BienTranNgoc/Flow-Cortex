package com.flowcortex.asset.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.api.SpaceAssetSummary;
import com.flowcortex.asset.domain.NewSpaceAsset;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class SpaceAssetStoreTest {

    private static final Instant NOW = Instant.parse("2026-11-11T10:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final SpaceAssetStore store = new SpaceAssetStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void insertIfAbsentChecksInsertedRowCount() {
        NewSpaceAsset asset = new NewSpaceAsset(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "run", "video", "Clip", "Clip", 1, "media", "k/clip.mp4",
                "video/mp4", 1024L, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "WF");
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1).thenReturn(0);

        assertThat(store.insertIfAbsent(asset)).isTrue();
        assertThat(store.insertIfAbsent(asset)).isFalse();
    }

    @Test
    void existsByMediaAssetIdAndPointsAtObjectHandleBooleanAndNull() {
        UUID mediaId = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(Boolean.TRUE)
                .thenReturn(Boolean.FALSE)
                .thenReturn(Boolean.TRUE)
                .thenReturn(null);

        assertThat(store.existsByMediaAssetId(mediaId)).isTrue();
        assertThat(store.existsByMediaAssetId(mediaId)).isFalse();
        assertThat(store.pointsAtObject("media", "k/a")).isTrue();
        assertThat(store.pointsAtObject("media", "k/b")).isFalse();
    }

    @Test
    void findInSpaceShortCircuitsEmptyAndMapsRows() throws SQLException {
        UUID spaceId = UUID.randomUUID();
        assertThat(store.findInSpace(spaceId, List.of())).isEmpty();
        verifyNoInteractions(jdbc);

        UUID id = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("kind")).thenReturn("image");
        when(rs.getString("title")).thenReturn("Banner");
        when(rs.getString("mime_type")).thenReturn("image/png");
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<SpaceAssetSummary> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        assertThat(store.findInSpace(spaceId, List.of(id)))
                .containsExactly(new SpaceAssetSummary(id, "image", "Banner", "image/png"));
    }

    @Test
    void runTitleVersionAndMaxRunTitleVersionHandleEmptyAndNull() {
        UUID runId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class), eq(Integer.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(3));

        assertThat(store.runTitleVersion(runId)).isEqualTo(OptionalInt.empty());
        assertThat(store.runTitleVersion(runId)).isEqualTo(OptionalInt.of(3));

        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class)))
                .thenReturn(4)
                .thenReturn(null);

        assertThat(store.maxRunTitleVersion(spaceId, "Base", runId)).isEqualTo(4);
        assertThat(store.maxRunTitleVersion(spaceId, "Base", runId)).isZero();
    }
}
