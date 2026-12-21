package com.flowcortex.asset.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.domain.AssetRequestRejected;
import com.flowcortex.asset.infrastructure.AssetMutationStore.LiveAsset;
import com.flowcortex.asset.infrastructure.AssetMutationStore.TagState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class AssetMutationStoreTest {

    private static final Instant NOW = Instant.parse("2026-11-11T10:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final AssetMutationStore store = new AssetMutationStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID spaceId = UUID.randomUUID();

    @Test
    void lockLiveShortCircuitsEmptyAndMapsRows() throws SQLException {
        assertThat(store.lockLive(spaceId, List.of())).isEmpty();
        verifyNoInteractions(jdbc);

        UUID id = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("title")).thenReturn("Title");
        when(rs.getObject("owner_id", UUID.class)).thenReturn(owner);
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            handler.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        assertThat(store.lockLive(spaceId, List.of(id)))
                .containsEntry(id, new LiveAsset(id, "Title", owner));
    }

    @Test
    void requireWithinTagLimitHandlesEmptyNullWithinAndOverLimit() {
        store.requireWithinTagLimit(List.of());
        verifyNoInteractions(jdbc);

        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class)))
                .thenReturn(null)
                .thenReturn(AssetMutationStore.MAX_TAGS)
                .thenReturn(AssetMutationStore.MAX_TAGS + 1);

        assertThatCode(() -> store.requireWithinTagLimit(List.of("a", "b"))).doesNotThrowAnyException();
        assertThatCode(() -> store.requireWithinTagLimit(List.of("a"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> store.requireWithinTagLimit(List.of("a", "b")))
                .isInstanceOf(AssetRequestRejected.class)
                .extracting(e -> ((AssetRequestRejected) e).parameter()).isEqualTo("tags");
    }

    @Test
    void spaceLabelsHandlesEmptyExistingAndFreshLabels() throws SQLException {
        assertThat(store.spaceLabels(spaceId, List.of())).isEmpty();
        verifyNoInteractions(jdbc);

        ResultSet rs1 = mock(ResultSet.class);
        when(rs1.getString("typed")).thenReturn("sale");
        when(rs1.getString("existing")).thenReturn("Sale");
        ResultSet rs2 = mock(ResultSet.class);
        when(rs2.getString("typed")).thenReturn("Fresh");
        when(rs2.getString("existing")).thenReturn(null);
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            handler.processRow(rs1);
            handler.processRow(rs2);
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        assertThat(store.spaceLabels(spaceId, List.of("sale", "Fresh", "sale")))
                .containsEntry("sale", "Sale")
                .containsEntry("Fresh", "Fresh");
    }

    @Test
    void updateSkipsNoOpAndUpdatesPresentFields() {
        UUID id = UUID.randomUUID();
        store.update(id, spaceId, Optional.empty(), Optional.empty());
        verifyNoInteractions(jdbc);

        store.update(id, spaceId, Optional.of("New"), Optional.empty());
        store.update(id, spaceId, Optional.empty(), Optional.of(true));
        store.update(id, spaceId, Optional.of("Both"), Optional.of(false));
        verify(jdbc, times(3)).update(anyString(), any(MapSqlParameterSource.class));
    }

    @Test
    void replaceTagsSetFavoriteTagStatesInsertDeleteAndMarkTrashed() throws SQLException {
        UUID id = UUID.randomUUID();
        UUID caller = UUID.randomUUID();

        store.replaceTags(id, spaceId, List.of("A", "B"));
        verify(jdbc, times(3)).update(anyString(), any(MapSqlParameterSource.class));

        store.setFavorite(spaceId, List.of(id), true);
        store.insertTag(spaceId, List.of(id), "A");
        store.deleteTag(spaceId, List.of(id), "A");
        verify(jdbc, times(6)).update(anyString(), any(MapSqlParameterSource.class));

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("asset_id", UUID.class)).thenReturn(id);
        when(rs.getInt("n")).thenReturn(4);
        when(rs.getBoolean("has_key")).thenReturn(true);
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            handler.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        Map<UUID, TagState> states = store.tagStates(List.of(id), "A");
        assertThat(states).containsEntry(id, new TagState(4, true));

        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(id));
        assertThat(store.markTrashed(spaceId, List.of(id), caller)).containsExactly(id);
    }
}
