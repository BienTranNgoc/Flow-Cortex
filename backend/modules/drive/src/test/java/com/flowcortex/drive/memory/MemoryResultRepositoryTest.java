package com.flowcortex.drive.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.domain.BackfillReconciler.Key;
import com.flowcortex.drive.domain.BackfillReconciler.SpaceKeys;
import com.flowcortex.drive.domain.DriveRoles.ContentType;
import com.flowcortex.drive.domain.MemoryFilter;
import com.flowcortex.drive.domain.MemoryFilter.SizeBucket;
import com.flowcortex.drive.domain.MemoryProjector.Entry;
import com.flowcortex.drive.memory.MemoryResultRepository.Flag;
import com.flowcortex.drive.memory.MemoryResultRepository.Page;
import com.flowcortex.drive.memory.MemoryResultRepository.Replaced;
import com.flowcortex.drive.memory.MemoryResultRepository.Stored;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class MemoryResultRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-11-10T10:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final MemoryResultRepository repository = new MemoryResultRepository(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID spaceId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();

    private static Entry entry(String key, ContentType kind) {
        return new Entry(UUID.randomUUID(), 1, key, kind, "Title", "Preview", "bucket", "obj/key",
                "file.png", "image/png", 123L, NOW);
    }

    private ResultSet storedResultSet(UUID id, String kind) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getObject("space_id", UUID.class)).thenReturn(spaceId);
        when(rs.getObject("owner_id", UUID.class)).thenReturn(ownerId);
        when(rs.getObject("run_id", UUID.class)).thenReturn(runId);
        when(rs.getObject("run_step_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getInt("step_order")).thenReturn(2);
        when(rs.getString("result_key")).thenReturn("step/file.png");
        when(rs.getString("kind")).thenReturn(kind);
        when(rs.getString("title")).thenReturn("Title");
        when(rs.getString("preview_text")).thenReturn("Preview");
        when(rs.getString("bucket")).thenReturn("bucket");
        when(rs.getString("object_key")).thenReturn("obj/key");
        when(rs.getString("file_name")).thenReturn("file.png");
        when(rs.getString("mime_type")).thenReturn("image/png");
        when(rs.getLong("size_bytes")).thenReturn(512L);
        when(rs.getTimestamp("result_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getBoolean("pinned")).thenReturn(true);
        when(rs.getBoolean("hidden")).thenReturn(false);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));
        return rs;
    }

    @Test
    @SuppressWarnings("unchecked")
    void replaceRunCountsInsertedUpdatedUnchangedAndDeletesStaleKeys() throws SQLException {
        Entry e1 = entry("k1", ContentType.TEXT);
        Entry e2 = entry("k2", ContentType.IMAGE);
        Entry e3 = entry("k3", ContentType.VIDEO);
        AtomicInteger call = new AtomicInteger();

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<Boolean> mapper = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            int idx = call.getAndIncrement();
            if (idx == 0) {
                when(rs.getBoolean("inserted")).thenReturn(true);
                return List.of(mapper.mapRow(rs, 0));
            }
            if (idx == 1) {
                when(rs.getBoolean("inserted")).thenReturn(false);
                return List.of(mapper.mapRow(rs, 0));
            }
            return List.of();
        });
        when(jdbc.update(contains("NOT IN (:keys)"), any(SqlParameterSource.class))).thenReturn(2);

        Replaced replaced = repository.replaceRun(spaceId, ownerId, runId, List.of(e1, e2, e3));

        assertThat(replaced).isEqualTo(new Replaced(1, 1, 2));
    }

    @Test
    void replaceRunWithEmptyEntriesDeletesAllRunRows() {
        when(jdbc.update(contains("DELETE FROM memory_result WHERE run_id = :runId"), any(SqlParameterSource.class)))
                .thenReturn(3);

        Replaced replaced = repository.replaceRun(spaceId, ownerId, runId, List.of());

        assertThat(replaced).isEqualTo(new Replaced(0, 0, 3));
        verify(jdbc, never()).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
    }

    @Test
    void listReturnsEmptyPageWhenTotalIsZero() {
        MemoryFilter filter = MemoryFilter.parse(null, null, null, null, null, null, null, 0, 20, NOW).filter();
        when(jdbc.queryForObject(contains("SELECT count(*)"), any(SqlParameterSource.class), any(Class.class)))
                .thenReturn(0L);

        Page page = repository.list(spaceId, filter);

        assertThat(page).isEqualTo(new Page(List.of(), 0L));
        verify(jdbc, never()).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void listMapsRowsWhenTotalIsPositive() throws SQLException {
        MemoryFilter filter = MemoryFilter.parse("hello", null, null, null, null, null, null, 1, 10, NOW).filter();
        UUID rowId = UUID.randomUUID();
        ResultSet rs = storedResultSet(rowId, "image");
        when(jdbc.queryForObject(contains("SELECT count(*)"), any(SqlParameterSource.class), any(Class.class)))
                .thenReturn(1L);
        when(jdbc.query(contains("ORDER BY"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<Stored>) inv.getArgument(2)).mapRow(rs, 0)));

        Page page = repository.list(spaceId, filter);

        assertThat(page.total()).isEqualTo(1L);
        assertThat(page.items()).hasSize(1);
        Stored stored = page.items().getFirst();
        assertThat(stored.id()).isEqualTo(rowId);
        assertThat(stored.kind()).isEqualTo(ContentType.IMAGE);
        assertThat(stored.pinned()).isTrue();
        assertThat(stored.hidden()).isFalse();
        assertThat(stored.sizeBytes()).isEqualTo(512L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void bucketCountsReadsAllSizeBuckets() throws SQLException {
        MemoryFilter filter = MemoryFilter.parse(null, null, null, null, null, List.of("lt1mb"), null, 0, 20, NOW)
                .filter();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("b0")).thenReturn(5L);
        when(rs.getLong("b1")).thenReturn(2L);
        when(rs.getLong("b2")).thenReturn(1L);
        when(jdbc.queryForObject(contains("FILTER (WHERE"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> ((RowMapper<Map<SizeBucket, Long>>) inv.getArgument(2)).mapRow(rs, 0));

        Map<SizeBucket, Long> counts = repository.bucketCounts(spaceId, filter);

        assertThat(counts)
                .containsEntry(SizeBucket.LT_1MB, 5L)
                .containsEntry(SizeBucket.BETWEEN_1_AND_50MB, 2L)
                .containsEntry(SizeBucket.GT_50MB, 1L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pinnedAndFindUseStoredRowMapper() throws SQLException {
        UUID rowId = UUID.randomUUID();
        ResultSet rs = storedResultSet(rowId, "text");
        when(jdbc.query(contains("AND pinned"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<Stored>) inv.getArgument(2)).mapRow(rs, 0)));
        when(jdbc.query(contains("WHERE space_id = :spaceId AND id = :id"), any(SqlParameterSource.class),
                any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<Stored>) inv.getArgument(2)).mapRow(rs, 0)));

        List<Stored> pinned = repository.pinned(spaceId, 20);
        Optional<Stored> found = repository.find(spaceId, rowId);

        assertThat(pinned).hasSize(1);
        assertThat(pinned.getFirst().kind()).isEqualTo(ContentType.TEXT);
        assertThat(found).isPresent();
        assertThat(found.get().id()).isEqualTo(rowId);
    }

    @Test
    void setFlagUpdatesPinnedAndHiddenColumns() {
        UUID id = UUID.randomUUID();
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);

        assertThat(repository.setFlag(spaceId, id, Flag.PINNED, true)).isEqualTo(1);
        assertThat(repository.setFlag(spaceId, id, Flag.HIDDEN, false)).isEqualTo(1);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sqlCaptor.capture(), paramCaptor.capture());
        assertThat(sqlCaptor.getAllValues().get(0)).contains("SET pinned = :value");
        assertThat(sqlCaptor.getAllValues().get(1)).contains("SET hidden = :value");
        assertThat(paramCaptor.getAllValues().get(0).getValue("now")).isEqualTo(Timestamp.from(NOW));
    }

    @Test
    void keysBySpaceReturnsEmptyForEmptyRunIds() {
        assertThat(repository.keysBySpace(List.of())).isEmpty();
        verifyNoInteractions(jdbc);
    }

    @Test
    void keysBySpaceGroupsKeysBySpaceAndOwner() throws SQLException {
        UUID space2 = UUID.randomUUID();
        UUID owner2 = UUID.randomUUID();
        UUID run2 = UUID.randomUUID();

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            ResultSet row1 = mock(ResultSet.class);
            when(row1.getObject("space_id", UUID.class)).thenReturn(spaceId);
            when(row1.getObject("owner_id", UUID.class)).thenReturn(ownerId);
            when(row1.getObject("run_id", UUID.class)).thenReturn(runId);
            when(row1.getString("result_key")).thenReturn("k1");
            handler.processRow(row1);

            ResultSet row2 = mock(ResultSet.class);
            when(row2.getObject("space_id", UUID.class)).thenReturn(spaceId);
            when(row2.getObject("owner_id", UUID.class)).thenReturn(ownerId);
            when(row2.getObject("run_id", UUID.class)).thenReturn(runId);
            when(row2.getString("result_key")).thenReturn("k2");
            handler.processRow(row2);

            ResultSet row3 = mock(ResultSet.class);
            when(row3.getObject("space_id", UUID.class)).thenReturn(space2);
            when(row3.getObject("owner_id", UUID.class)).thenReturn(owner2);
            when(row3.getObject("run_id", UUID.class)).thenReturn(run2);
            when(row3.getString("result_key")).thenReturn("k3");
            handler.processRow(row3);
            return null;
        }).when(jdbc).query(contains("run_id IN (:runIds)"), any(SqlParameterSource.class),
                any(RowCallbackHandler.class));

        Map<UUID, SpaceKeys> grouped = repository.keysBySpace(List.of(runId, run2));

        assertThat(grouped).containsOnlyKeys(spaceId, space2);
        assertThat(grouped.get(spaceId).ownerId()).isEqualTo(ownerId);
        assertThat(grouped.get(spaceId).keys()).containsExactlyInAnyOrder(new Key(runId, "k1"), new Key(runId, "k2"));
        assertThat(grouped.get(space2).ownerId()).isEqualTo(owner2);
        assertThat(grouped.get(space2).keys()).containsExactly(new Key(run2, "k3"));
    }
}
