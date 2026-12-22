package com.flowcortex.drive.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.item.DriveItemRepository.UploadUsage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class DriveItemRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-11-10T08:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final DriveItemRepository repository = new DriveItemRepository(jdbc);

    private final UUID spaceId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();

    private DriveItemRow uploadRow(UUID id, long bytes) {
        return new DriveItemRow(id, spaceId, ownerId, "Logo", "image", "logo", null, DriveItemRow.SOURCE_UPLOAD,
                "flowcortex-media", "drive/" + spaceId + "/" + id, "logo.png", "image/png", bytes, null, null,
                NOW, NOW);
    }

    private ResultSet rowResultSet(UUID id) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getObject("space_id", UUID.class)).thenReturn(spaceId);
        when(rs.getObject("owner_id", UUID.class)).thenReturn(ownerId);
        when(rs.getString("name")).thenReturn("Logo");
        when(rs.getString("content_type")).thenReturn("image");
        when(rs.getString("semantic_role")).thenReturn("logo");
        when(rs.getString("text_value")).thenReturn(null);
        when(rs.getString("source")).thenReturn(DriveItemRow.SOURCE_UPLOAD);
        when(rs.getString("bucket")).thenReturn("flowcortex-media");
        when(rs.getString("object_key")).thenReturn("drive/k");
        when(rs.getString("file_name")).thenReturn("logo.png");
        when(rs.getString("mime_type")).thenReturn("image/png");
        when(rs.getObject("size_bytes", Long.class)).thenReturn(1024L);
        when(rs.getObject("run_id", UUID.class)).thenReturn(null);
        when(rs.getObject("step_order", Integer.class)).thenReturn(null);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));
        return rs;
    }

    @Test
    void insertPassesAllRowColumns() {
        UUID id = UUID.randomUUID();
        DriveItemRow row = uploadRow(id, 500L);

        repository.insert(row);

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(contains("INSERT INTO drive_item"), params.capture());
        assertThat(params.getValue().getValue("id")).isEqualTo(id);
        assertThat(params.getValue().getValue("space")).isEqualTo(spaceId);
        assertThat(params.getValue().getValue("bytes")).isEqualTo(500L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void uploadUsageReadsItemsAndBytesFromResultSet() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("items")).thenReturn(2L);
        when(rs.getLong("bytes")).thenReturn(4096L);
        when(jdbc.queryForObject(contains("COALESCE(sum(size_bytes), 0)"), any(SqlParameterSource.class),
                any(RowMapper.class)))
                .thenAnswer(inv -> ((RowMapper<UploadUsage>) inv.getArgument(2)).mapRow(rs, 0));

        UploadUsage usage = repository.uploadUsage(spaceId);

        assertThat(usage).isEqualTo(new UploadUsage(2L, 4096L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void insertUploadWithinQuotaInsertsWhenWithinLimitsAndRefusesWhenOverItemOrByteCap() {
        DriveItemRow row = uploadRow(UUID.randomUUID(), 500L);
        when(jdbc.queryForList(contains("pg_advisory_xact_lock"), any(SqlParameterSource.class)))
                .thenReturn(List.of());

        when(jdbc.queryForObject(contains("COALESCE(sum(size_bytes), 0)"), any(SqlParameterSource.class),
                any(RowMapper.class))).thenReturn(new UploadUsage(1L, 400L));
        assertThat(repository.insertUploadWithinQuota(row, 2L, 900L)).isTrue();
        verify(jdbc).update(contains("INSERT INTO drive_item"), any(SqlParameterSource.class));

        when(jdbc.queryForObject(contains("COALESCE(sum(size_bytes), 0)"), any(SqlParameterSource.class),
                any(RowMapper.class))).thenReturn(new UploadUsage(2L, 400L));
        assertThat(repository.insertUploadWithinQuota(row, 2L, 10_000L)).isFalse();

        when(jdbc.queryForObject(contains("COALESCE(sum(size_bytes), 0)"), any(SqlParameterSource.class),
                any(RowMapper.class))).thenReturn(new UploadUsage(0L, 501L));
        assertThat(repository.insertUploadWithinQuota(row, 10L, 1000L)).isFalse();

        verify(jdbc, org.mockito.Mockito.times(1))
                .update(contains("INSERT INTO drive_item"), any(SqlParameterSource.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageAndFindMapDriveItemRows() throws SQLException {
        UUID id = UUID.randomUUID();
        ResultSet rs = rowResultSet(id);
        when(jdbc.query(contains("ORDER BY created_at DESC"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<DriveItemRow>) inv.getArgument(2)).mapRow(rs, 0)));
        when(jdbc.query(contains("WHERE space_id = :space AND id = :id"), any(SqlParameterSource.class),
                any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<DriveItemRow>) inv.getArgument(2)).mapRow(rs, 0)));

        List<DriveItemRow> page = repository.page(spaceId, "logo", "image", 2, 10);
        Optional<DriveItemRow> found = repository.find(spaceId, id);

        assertThat(page).hasSize(1);
        assertThat(page.getFirst().id()).isEqualTo(id);
        assertThat(page.getFirst().isMedia()).isTrue();
        assertThat(found).isPresent();
        assertThat(found.get().fileName()).isEqualTo("logo.png");
    }

    @Test
    void countReturnsTotalOrZeroWhenNull() {
        when(jdbc.queryForObject(contains("SELECT count(*)"), any(SqlParameterSource.class), any(Class.class)))
                .thenReturn(7L);
        assertThat(repository.count(spaceId, null, null)).isEqualTo(7L);

        when(jdbc.queryForObject(contains("SELECT count(*)"), any(SqlParameterSource.class), any(Class.class)))
                .thenReturn(null);
        assertThat(repository.count(spaceId, null, null)).isZero();
    }

    @Test
    void updateAndDeleteReturnAffectedRowCount() {
        UUID id = UUID.randomUUID();
        when(jdbc.update(contains("UPDATE drive_item"), any(SqlParameterSource.class))).thenReturn(1);
        when(jdbc.update(contains("DELETE FROM drive_item"), any(SqlParameterSource.class))).thenReturn(1);

        assertThat(repository.update(spaceId, id, "New Name", "logo", null, NOW)).isEqualTo(1);
        assertThat(repository.delete(spaceId, id)).isEqualTo(1);
        verify(jdbc, never()).queryForList(anyString(), any(SqlParameterSource.class));
    }
}
