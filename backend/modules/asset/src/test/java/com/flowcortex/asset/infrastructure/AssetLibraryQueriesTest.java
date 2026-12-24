package com.flowcortex.asset.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.domain.AssetQuery.GroupsQuery;
import com.flowcortex.asset.domain.AssetQuery.ListQuery;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.AssetRow;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.Counts;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.GroupRow;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.KindUsage;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.TagCount;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class AssetLibraryQueriesTest {

    private static final Instant MARK = Instant.parse("2026-11-11T10:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final AssetLibraryQueries queries = new AssetLibraryQueries(jdbc);
    private final UUID spaceId = UUID.randomUUID();

    private static ResultSet assetResultSet(UUID id, Instant missingAt) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("kind")).thenReturn("image");
        when(rs.getString("title")).thenReturn("Cover");
        when(rs.getString("source")).thenReturn("run");
        when(rs.getString("mime_type")).thenReturn("image/png");
        when(rs.getLong("bytes")).thenReturn(256L);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(MARK));
        when(rs.getObject("run_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getObject("workflow_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getString("workflow_name")).thenReturn("WF");
        when(rs.getBoolean("favorite")).thenReturn(true);
        when(rs.getTimestamp("missing_at")).thenReturn(missingAt == null ? null : Timestamp.from(missingAt));
        when(rs.getString("bucket")).thenReturn("media");
        when(rs.getString("object_key")).thenReturn("k/cover.png");
        return rs;
    }

    @Test
    void countsMapsAllColumnsWithAndWithoutKindFilter() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("all_count")).thenReturn(10L);
        when(rs.getLong("video_count")).thenReturn(4L);
        when(rs.getLong("image_count")).thenReturn(5L);
        when(rs.getLong("audio_count")).thenReturn(1L);
        when(rs.getLong("document_count")).thenReturn(3L);
        when(rs.getLong("favorite_count")).thenReturn(2L);
        when(rs.getLong("total_count")).thenReturn(5L);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<Counts> mapper = inv.getArgument(2);
                    return mapper.mapRow(rs, 0);
                });

        ListQuery unfiltered = ListQuery.parse(Map.of(), MARK);
        ListQuery filtered = ListQuery.parse(Map.of("kind", List.of("image")), MARK);

        assertThat(queries.counts(spaceId, unfiltered.filters(), MARK))
                .isEqualTo(new Counts(10, 4, 5, 1, 3, 2, 5));
        assertThat(queries.counts(spaceId, filtered.filters(), MARK))
                .isEqualTo(new Counts(10, 4, 5, 1, 3, 2, 5));
    }

    @Test
    void pageAndOneMapAssetRowsIncludingMissingFlag() throws SQLException {
        UUID presentId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        ResultSet rsPresent = assetResultSet(presentId, null);
        ResultSet rsMissing = assetResultSet(missingId, MARK);

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<AssetRow> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rsPresent, 0), mapper.mapRow(rsMissing, 1));
                });

        List<AssetRow> page = queries.page(spaceId, ListQuery.parse(Map.of(), MARK), null, MARK);
        assertThat(page).hasSize(2);
        assertThat(page.get(0).missing()).isFalse();
        assertThat(page.get(1).missing()).isTrue();

        Optional<AssetRow> one = queries.one(spaceId, presentId);
        assertThat(one).isPresent();
        assertThat(one.get().id()).isEqualTo(presentId);
    }

    @Test
    void tagsOfShortCircuitsEmptyAndCollectsMultipleTagsPerAsset() throws SQLException {
        assertThat(queries.tagsOf(spaceId, List.of())).isEmpty();
        verifyNoInteractions(jdbc);

        UUID id = UUID.randomUUID();
        ResultSet rs1 = mock(ResultSet.class);
        when(rs1.getObject("asset_id", UUID.class)).thenReturn(id);
        when(rs1.getString("label")).thenReturn("Hero");
        ResultSet rs2 = mock(ResultSet.class);
        when(rs2.getObject("asset_id", UUID.class)).thenReturn(id);
        when(rs2.getString("label")).thenReturn("Launch");

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            handler.processRow(rs1);
            handler.processRow(rs2);
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        assertThat(queries.tagsOf(spaceId, List.of(id))).containsEntry(id, List.of("Hero", "Launch"));
    }

    @Test
    void groupsCollatesMultipleItemsUnderSameGroupAndGroupCountHandlesNull() throws SQLException {
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        ResultSet rs1 = assetResultSet(a1, null);
        when(rs1.getString("group_key")).thenReturn("upload");
        when(rs1.getLong("group_count")).thenReturn(2L);
        when(rs1.getLong("group_runs")).thenReturn(1L);
        when(rs1.getTimestamp("group_latest")).thenReturn(Timestamp.from(MARK));
        when(rs1.getString("group_workflow_name")).thenReturn(null);

        ResultSet rs2 = assetResultSet(a2, null);
        when(rs2.getString("group_key")).thenReturn("upload");

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            handler.processRow(rs1);
            handler.processRow(rs2);
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        GroupsQuery query = GroupsQuery.parse(Map.of(), MARK);
        List<GroupRow> rows = queries.groups(spaceId, query, MARK);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).key()).isEqualTo("upload");
        assertThat(rows.get(0).items()).hasSize(2);

        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(4L)
                .thenReturn(null);
        assertThat(queries.groupCount(spaceId, query, MARK)).isEqualTo(4L);
        assertThat(queries.groupCount(spaceId, query, MARK)).isZero();
    }

    @Test
    void usageAndTagsMapResultRows() throws SQLException {
        ResultSet usageRs = mock(ResultSet.class);
        when(usageRs.getString("kind")).thenReturn("video");
        when(usageRs.getLong("asset_count")).thenReturn(3L);
        when(usageRs.getLong("total_bytes")).thenReturn(9000L);

        ResultSet tagRs = mock(ResultSet.class);
        when(tagRs.getString("label")).thenReturn("Sale");
        when(tagRs.getLong("tag_count")).thenReturn(7L);

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0);
                    @SuppressWarnings("unchecked")
                    RowMapper<Object> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(sql.contains("GROUP BY kind") ? usageRs : tagRs, 0));
                });

        assertThat(queries.usage(spaceId)).containsExactly(new KindUsage("video", 3L, 9000L));
        assertThat(queries.tags(spaceId)).containsExactly(new TagCount("Sale", 7L));
    }
}
