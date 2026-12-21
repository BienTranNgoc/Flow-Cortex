package com.flowcortex.entity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.api.AssetUser;
import com.flowcortex.entity.domain.EntityChanges.Change;
import com.flowcortex.entity.domain.EntitySnapshot;
import com.flowcortex.entity.domain.TagLabels;
import com.flowcortex.entity.infrastructure.EntityStore.EntityFilter;
import com.flowcortex.entity.infrastructure.EntityStore.EntityRow;
import com.flowcortex.entity.infrastructure.EntityStore.NewEntity;
import com.flowcortex.entity.infrastructure.EntityStore.PartRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class EntityStoreTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");
    private static final Instant EARLIER = Instant.parse("2026-11-19T08:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final EntityStore store = new EntityStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID entityId = UUID.randomUUID();
    private final UUID spaceId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @Test
    @SuppressWarnings("unchecked")
    void insertMapsReturnedIdAndHandlesConflict() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(entityId);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<UUID>) inv.getArgument(2)).mapRow(rs, 0)))
                .thenReturn(List.of());

        NewEntity withCategory = new NewEntity(entityId, spaceId, userId, "brand", "nodi", "Nodi",
                Map.of("tagline", "Warm"), "Đồ uống");
        assertThat(store.insert(withCategory)).contains(entityId);

        NewEntity withoutCategory = new NewEntity(entityId, spaceId, userId, "brand", "nodi", "Nodi",
                Map.of(), null);
        assertThat(store.insert(withoutCategory)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void findLiveAndLockLiveMapEntityRow() throws SQLException {
        ResultSet rs = mockEntityRowResultSet();
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<EntityRow>) inv.getArgument(2)).mapRow(rs, 0)));

        Optional<EntityRow> found = store.findLive(entityId, spaceId);
        Optional<EntityRow> locked = store.lockLive(entityId, spaceId);

        assertThat(found).isPresent();
        assertThat(found.get().id()).isEqualTo(entityId);
        assertThat(found.get().fields()).containsEntry("tagline", "Fresh");
        assertThat(locked).isPresent();

        ArgumentCaptor<String> sqls = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).query(sqls.capture(), any(SqlParameterSource.class), any(RowMapper.class));
        assertThat(sqls.getAllValues().get(0)).doesNotContain("FOR UPDATE");
        assertThat(sqls.getAllValues().get(1)).endsWith(" FOR UPDATE");
    }

    @Test
    void updateWritesRowAndTranslatesDuplicateKey() {
        store.update(entityId, 2, "nodi-2", "Nodi 2", Map.of("tagline", "New"), "Food");
        store.update(entityId, 3, "nodi-3", "Nodi 3", Map.of(), null);

        when(jdbc.update(anyString(), any(SqlParameterSource.class)))
                .thenThrow(new DuplicateKeyException("dup"));
        assertThatThrownBy(() -> store.update(entityId, 4, "taken", "Nodi", Map.of(), null))
                .isInstanceOf(HandleTakenException.class);
    }

    @Test
    void replacePartsPreservesExistingIdsAndSkipsBatchWhenEmpty() {
        UUID keptAsset = UUID.randomUUID();
        UUID keptPartId = UUID.randomUUID();
        UUID newAsset = UUID.randomUUID();

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("entity_id", UUID.class)).thenReturn(entityId);
            when(rs.getObject("id", UUID.class)).thenReturn(keptPartId);
            when(rs.getObject("asset_id", UUID.class)).thenReturn(keptAsset);
            when(rs.getString("role")).thenReturn("logo");
            when(rs.getString("label")).thenReturn("Main");
            when(rs.getInt("sort")).thenReturn(0);
            when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(EARLIER));
            handler.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        store.replaceParts(entityId, List.of(
                new EntitySnapshot.Part(keptAsset, "logo", "Main", 0),
                new EntitySnapshot.Part(keptAsset, "logo", "Main", 1),
                new EntitySnapshot.Part(newAsset, "logo", null, 2)));

        ArgumentCaptor<SqlParameterSource[]> batch = ArgumentCaptor.forClass(SqlParameterSource[].class);
        verify(jdbc).batchUpdate(anyString(), batch.capture());
        SqlParameterSource[] rows = batch.getValue();
        assertThat(rows).hasSize(3);
        assertThat(rows[0].getValue("id")).isEqualTo(keptPartId);
        assertThat(rows[0].getValue("created")).isEqualTo(Timestamp.from(EARLIER));
        assertThat(rows[1].getValue("id")).isNotEqualTo(keptPartId);
        assertThat(rows[2].getValue("labelKey")).isNull();
    }

    @Test
    void replacePartsWithEmptyListDeletesWithoutBatchInsert() {
        store.replaceParts(entityId, List.of());

        verify(jdbc).update(anyString(), any(SqlParameterSource.class));
        verify(jdbc, never()).batchUpdate(anyString(), any(SqlParameterSource[].class));
    }

    @Test
    void replaceTagsHandlesNonEmptyAndEmptyLists() {
        store.replaceTags(entityId, List.of(new TagLabels.Tag("sale", "Sale")));

        verify(jdbc).batchUpdate(anyString(), any(SqlParameterSource[].class));

        store.replaceTags(entityId, List.of());

        ArgumentCaptor<String> sqls = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sqls.capture(), any(SqlParameterSource.class));
        assertThat(sqls.getAllValues().get(0)).contains("NOT IN (:keys)");
        assertThat(sqls.getAllValues().get(1)).doesNotContain("NOT IN");
    }

    @Test
    void appendVersionSerializesSnapshotAndChanges() {
        UUID assetId = UUID.randomUUID();
        EntitySnapshot snapshot = new EntitySnapshot("Nodi", "nodi", Map.of("voice", "warm"), "Drinks",
                List.of("Sale"), List.of(new EntitySnapshot.Part(assetId, "logo", "Main", 0)));
        List<Change> changes = List.of(
                Change.created(),
                new Change("tagsChanged", List.of("Sale"), List.of("Old"), null),
                Change.restored(1));

        store.appendVersion(entityId, 2, snapshot, changes);

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), params.capture());
        String snapJson = (String) params.getValue().getValue("snapshot");
        String changesJson = (String) params.getValue().getValue("changes");
        assertThat(snapJson).contains(assetId.toString()).contains("Nodi");
        assertThat(changesJson).contains("\"added\":[\"Sale\"]").contains("\"removed\":[\"Old\"]").contains("\"from\":1");
    }

    @Test
    void trashReturnsWhetherRowWasUpdated() {
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1).thenReturn(0);

        assertThat(store.trash(entityId, spaceId, userId)).isTrue();
        assertThat(store.trash(entityId, spaceId, userId)).isFalse();
    }

    @Test
    void liveHandlesWithBaseTruncatesStemAndHandleHeldByAnotherHandlesNull() {
        String longBase = "a".repeat(60);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(String.class)))
                .thenReturn(List.of("a".repeat(40), "a".repeat(40) + "-2"));

        Set<String> handles = store.liveHandlesWithBase(spaceId, longBase);
        assertThat(handles).hasSize(2);

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(Boolean.TRUE).thenReturn(Boolean.FALSE).thenReturn(null);
        assertThat(store.handleHeldByAnother(spaceId, "nodi", entityId)).isTrue();
        assertThat(store.handleHeldByAnother(spaceId, "nodi", entityId)).isFalse();
        assertThat(store.handleHeldByAnother(spaceId, "nodi", entityId)).isFalse();
    }

    @Test
    void spaceTagLabelsReturnsEmptyWithoutQueryAndKeepsFirstLabel() {
        assertThat(store.spaceTagLabels(spaceId, List.of())).isEmpty();
        verify(jdbc, never()).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("tag_key")).thenReturn("sale", "sale");
            when(rs.getString("tag_label")).thenReturn("Sale", "SALE");
            handler.processRow(rs);
            handler.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        assertThat(store.spaceTagLabels(spaceId, List.of("sale"))).containsExactly(Map.entry("sale", "Sale"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageAndCountByKindBuildWhereClauses() throws SQLException {
        ResultSet rs = mockEntityRowResultSet();
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<EntityRow>) inv.getArgument(2)).mapRow(rs, 0)));

        EntityFilter full = new EntityFilter("brand", "nodi", "sale", "drinks");
        EntityFilter empty = new EntityFilter(null, null, null, null);
        assertThat(store.page(spaceId, full, 1, 20)).hasSize(1);
        assertThat(store.page(spaceId, empty, 0, 10)).hasSize(1);

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            ResultSet countRs = mock(ResultSet.class);
            when(countRs.getString("kind")).thenReturn("brand");
            when(countRs.getLong("total")).thenReturn(3L);
            handler.processRow(countRs);
            return null;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        assertThat(store.countByKind(spaceId, full)).containsEntry("brand", 3L);
    }

    @Test
    void partsOfTagsOfAndAssetUsersHandleEmptyAndPopulatedQueries() {
        assertThat(store.partsOf(List.of())).isEmpty();
        assertThat(store.tagsOf(List.of())).isEmpty();
        assertThat(store.assetUsers(spaceId, List.of())).isEmpty();
        verify(jdbc, never()).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        UUID assetId = UUID.randomUUID();
        doAnswer(inv -> {
            String sql = inv.getArgument(0);
            RowCallbackHandler handler = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            if (sql.contains("space_entity_tag")) {
                when(rs.getObject("entity_id", UUID.class)).thenReturn(entityId);
                when(rs.getString("tag_label")).thenReturn("Sale");
                handler.processRow(rs);
            } else if (sql.contains("SELECT DISTINCT")) {
                when(rs.getObject("asset_id", UUID.class)).thenReturn(assetId);
                when(rs.getObject("id", UUID.class)).thenReturn(entityId);
                when(rs.getString("handle")).thenReturn("nodi");
                when(rs.getString("name")).thenReturn("Nodi");
                handler.processRow(rs);
            } else {
                when(rs.getObject("entity_id", UUID.class)).thenReturn(entityId);
                when(rs.getObject("id", UUID.class)).thenReturn(UUID.randomUUID());
                when(rs.getObject("asset_id", UUID.class)).thenReturn(assetId);
                when(rs.getString("role")).thenReturn("logo");
                when(rs.getString("label")).thenReturn("Main");
                when(rs.getInt("sort")).thenReturn(0);
                when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
                handler.processRow(rs);
            }
            return null;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        Map<UUID, List<PartRow>> parts = store.partsOf(List.of(entityId));
        Map<UUID, List<String>> tags = store.tagsOf(List.of(entityId));
        Map<UUID, List<AssetUser>> users = store.assetUsers(spaceId, List.of(assetId));

        assertThat(parts.get(entityId)).hasSize(1);
        assertThat(tags.get(entityId)).containsExactly("Sale");
        assertThat(users.get(assetId)).containsExactly(new AssetUser(entityId, "nodi", "Nodi"));
    }

    private ResultSet mockEntityRowResultSet() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(entityId);
        when(rs.getObject("space_id", UUID.class)).thenReturn(spaceId);
        when(rs.getString("kind")).thenReturn("brand");
        when(rs.getString("handle")).thenReturn("nodi");
        when(rs.getString("name")).thenReturn("Nodi");
        when(rs.getString("fields")).thenReturn("{\"tagline\":\"Fresh\"}");
        when(rs.getString("category_label")).thenReturn("Drinks");
        when(rs.getInt("version")).thenReturn(1);
        when(rs.getObject("created_by", UUID.class)).thenReturn(userId);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));
        return rs;
    }
}
