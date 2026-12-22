package com.flowcortex.trash.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.trash.api.TrashRecord;
import com.flowcortex.trash.domain.EmptyCursor;
import com.flowcortex.trash.infrastructure.TrashEntryStore.ClaimedEntry;
import com.flowcortex.trash.infrastructure.TrashEntryStore.ExpiredEntry;
import com.flowcortex.trash.infrastructure.TrashEntryStore.LockedEntry;
import com.flowcortex.trash.infrastructure.TrashEntryStore.OwnedEntry;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class TrashEntryStoreTest {

    private static final Instant NOW = Instant.parse("2026-10-01T12:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final TrashEntryStore store = new TrashEntryStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void upsertWritesRecordAndClockInstant() {
        UUID deletedBy = UUID.randomUUID();
        TrashRecord record = new TrashRecord("doc", "item-1", OWNER, deletedBy, "Report", "loc.root");

        store.upsert(record, "Report", "report");

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), params.capture());
        MapSqlParameterSource source = params.getValue();
        assertThat(source.getValue("type")).isEqualTo("doc");
        assertThat(source.getValue("itemId")).isEqualTo("item-1");
        assertThat(source.getValue("owner")).isEqualTo(OWNER);
        assertThat(source.getValue("deletedBy")).isEqualTo(deletedBy);
        assertThat(source.getValue("name")).isEqualTo("Report");
        assertThat(source.getSqlType("name")).isEqualTo(Types.VARCHAR);
        assertThat(source.getValue("nameKey")).isEqualTo("report");
        assertThat(source.getValue("location")).isEqualTo("loc.root");
        assertThat(source.getValue("now")).isEqualTo(Timestamp.from(NOW));
    }

    @Test
    void upsertSetsNameValueAndVarcharType() {
        TrashRecord record = new TrashRecord("doc", "item-1", OWNER, OWNER, "Report", "loc.root");
        store.upsert(record, null, "");

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), params.capture());
        assertThat(params.getValue().getValue("name")).isNull();
        assertThat(params.getValue().getSqlType("name")).isEqualTo(Types.VARCHAR);
    }

    @Test
    void deleteByItemReturnsWhetherAnyRowWasDeleted() {
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1, 0);

        assertThat(store.deleteByItem("doc", "item-1")).isTrue();
        assertThat(store.deleteByItem("doc", "item-2")).isFalse();
    }

    @Test
    void lockOwnedReturnsFirstUuidOrEmpty() {
        UUID entryId = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(entryId), List.of());

        assertThat(store.lockOwned("doc", "item-1", OWNER)).contains(entryId);
        assertThat(store.lockOwned("doc", "item-1", OWNER)).isEmpty();
    }

    @Test
    void deleteRemovesById() {
        UUID id = UUID.randomUUID();
        store.delete(id);

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), params.capture());
        assertThat(params.getValue().getValue("id")).isEqualTo(id);
    }

    @Test
    void ownedByRankAfterReturnsEmptyWhenRankMapIsEmpty() {
        assertThat(store.ownedByRankAfter(OWNER, Map.of(), Optional.empty(), 10)).isEmpty();
        verifyNoInteractions(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void ownedByRankAfterMapsRowsWithAndWithoutCursor() throws Exception {
        UUID id = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("item_type")).thenReturn("doc");
        when(rs.getString("item_id")).thenReturn("item-1");
        when(rs.getInt("purge_rank")).thenReturn(10);
        when(rs.getTimestamp("deleted_at")).thenReturn(Timestamp.from(NOW));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<OwnedEntry>) inv.getArgument(2)).mapRow(rs, 0)));

        List<OwnedEntry> first = store.ownedByRankAfter(OWNER, Map.of("doc", 10), Optional.empty(), 50);
        assertThat(first).hasSize(1);
        assertThat(first.getFirst().position()).isEqualTo(new EmptyCursor(10, NOW, id));

        EmptyCursor cursor = new EmptyCursor(10, NOW.minusSeconds(5), UUID.randomUUID());
        List<OwnedEntry> second = store.ownedByRankAfter(OWNER, Map.of("doc", 10, "note", 20),
                Optional.of(cursor), 50);
        assertThat(second).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void expiredBatchMapsRowsWithOptionalFilters() throws Exception {
        UUID id = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("item_id")).thenReturn("item-1");
        when(rs.getTimestamp("deleted_at")).thenReturn(Timestamp.from(NOW));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<ExpiredEntry>) inv.getArgument(2)).mapRow(rs, 0)));

        List<ExpiredEntry> plain = store.expiredBatch("doc", NOW, Optional.empty(), Optional.empty(), 100);
        assertThat(plain).containsExactly(new ExpiredEntry(id, "item-1", NOW));

        List<ExpiredEntry> filtered = store.expiredBatch("doc", NOW, Optional.of(NOW.minusSeconds(60)),
                Optional.of(new ExpiredEntry(id, "item-0", NOW.minusSeconds(120))), 100);
        assertThat(filtered).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void lockExpiredMapsRowAndHandlesMissing() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("item_type")).thenReturn("doc");
        when(rs.getString("item_id")).thenReturn("item-1");
        when(rs.getObject("owner_id", UUID.class)).thenReturn(OWNER);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<LockedEntry>) inv.getArgument(2)).mapRow(rs, 0)))
                .thenReturn(List.of());

        Optional<LockedEntry> locked = store.lockExpired(UUID.randomUUID(), NOW, Optional.of(NOW.minusSeconds(10)));
        assertThat(locked).contains(new LockedEntry("doc", "item-1", OWNER));

        assertThat(store.lockExpired(UUID.randomUUID(), NOW, Optional.empty())).isEmpty();
    }

    @Test
    void countExpiredOutsideHandlesEmptyAndNonEmptyTypesAndNullResult() {
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(5L, null, 2L);

        assertThat(store.countExpiredOutside(List.of(), NOW)).isEqualTo(5L);
        assertThat(store.countExpiredOutside(List.of("doc"), NOW)).isZero();
        assertThat(store.countExpiredOutside(List.of("doc"), NOW)).isEqualTo(2L);
    }

    @Test
    void countExpiredUnremindedHandlesEmptyTypesNullAndNonNull() {
        assertThat(store.countExpiredUnreminded(List.of(), NOW)).isZero();
        verifyNoInteractions(jdbc);

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(null, 3L);

        assertThat(store.countExpiredUnreminded(List.of("doc"), NOW)).isZero();
        assertThat(store.countExpiredUnreminded(List.of("doc"), NOW)).isEqualTo(3L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimForReminderHandlesEmptyTypesAndMapsRows() throws Exception {
        assertThat(store.claimForReminder(List.of(), NOW, NOW, 100)).isEmpty();
        verifyNoInteractions(jdbc);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("owner_id", UUID.class)).thenReturn(OWNER);
        when(rs.getTimestamp("deleted_at")).thenReturn(Timestamp.from(NOW));
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<ClaimedEntry>) inv.getArgument(2)).mapRow(rs, 0)));

        assertThat(store.claimForReminder(List.of("doc"), NOW, NOW, 100))
                .containsExactly(new ClaimedEntry(OWNER, NOW));
    }

    @Test
    void countOwnedHandlesEmptyTypesNullAndNonNull() {
        assertThat(store.countOwned(OWNER, List.of())).isZero();
        verifyNoInteractions(jdbc);

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(null, 7L);

        assertThat(store.countOwned(OWNER, List.of("doc"))).isZero();
        assertThat(store.countOwned(OWNER, List.of("doc"))).isEqualTo(7L);
    }
}
