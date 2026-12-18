package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class AuditLogRepositoryTest {

    private static final Instant T1 = Instant.parse("2026-11-15T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-11-15T11:00:00Z");
    private static final UUID ROW_ID = UUID.randomUUID();
    private static final UUID ACTOR_ID = UUID.randomUUID();

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final AuditLogRepository repository = new AuditLogRepository(jdbc);

    @SuppressWarnings("unchecked")
    @Test
    void pageBuildsAllConditionsWithCursorAndMapsRows() throws SQLException {
        AuditLogFilter full = AuditLogFilter.of("ada", "user.update", "user", "u-1", ACTOR_ID,
                "success", T1, T2);
        AuditLogCursor cursor = new AuditLogCursor(T2, ROW_ID);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        ArgumentCaptor<RowMapper<AuditLogRepository.Row>> mapperCaptor = ArgumentCaptor.forClass(RowMapper.class);
        when(jdbc.query(sqlCaptor.capture(), paramsCaptor.capture(), mapperCaptor.capture())).thenReturn(List.of());

        repository.page(full, cursor, 25);

        assertThat(sqlCaptor.getValue())
                .contains("WHERE")
                .contains("LIKE :pattern")
                .contains("action = :action")
                .contains("resource_type = :resourceType")
                .contains("resource_id = :resourceId")
                .contains("actor_user_id = :actorUserId")
                .contains("status = :status")
                .contains("occurred_at >= :from")
                .contains("occurred_at < :to")
                .contains("(occurred_at, id) < (:cursorAt, :cursorId)")
                .contains("LIMIT :limit");
        assertThat(paramsCaptor.getValue().getValue("limit")).isEqualTo(25);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(ROW_ID);
        when(rs.getObject("occurred_at", OffsetDateTime.class)).thenReturn(T1.atOffset(ZoneOffset.UTC));
        when(rs.getObject("actor_user_id", UUID.class)).thenReturn(ACTOR_ID);
        when(rs.getString("actor_email")).thenReturn("admin@x.io");
        when(rs.getString("actor_name")).thenReturn("Ada");
        when(rs.getString("action")).thenReturn("user.update");
        when(rs.getString("resource_type")).thenReturn("user");
        when(rs.getString("resource_id")).thenReturn("u-1");
        when(rs.getString("resource_label")).thenReturn("member@x.io");
        when(rs.getString("change_summary")).thenReturn("{\"a\":1}");
        when(rs.getString("status")).thenReturn("success");
        when(rs.getString("origin_source")).thenReturn("http");

        AuditLogRepository.Row mapped = mapperCaptor.getValue().mapRow(rs, 0);
        assertThat(mapped.id()).isEqualTo(ROW_ID);
        assertThat(mapped.changeSummary().get("a").asInt()).isEqualTo(1);
        assertThat(mapped.label()).isNotEqualTo("member@x.io");

        when(rs.getString("resource_type")).thenReturn("settings");
        when(rs.getString("change_summary")).thenReturn(null);
        AuditLogRepository.Row nonUser = mapperCaptor.getValue().mapRow(rs, 1);
        assertThat(nonUser.changeSummary()).isNull();
        assertThat(nonUser.label()).isEqualTo("member@x.io");
    }

    @Test
    void countHandlesEmptyFilterAndNullResult() {
        AuditLogFilter empty = AuditLogFilter.of(null, null, null, null, null, null, null, null);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(42L, (Long) null);

        assertThat(repository.count(empty)).isEqualTo(42L);
        assertThat(repository.count(empty)).isZero();
    }

    @Test
    void streamHandsMappedRowsToSink() throws SQLException {
        AuditLogFilter empty = AuditLogFilter.of(null, null, null, null, null, null, null, null);
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(ROW_ID);
        when(rs.getObject("occurred_at", OffsetDateTime.class)).thenReturn(T1.atOffset(ZoneOffset.UTC));
        when(rs.getObject("actor_user_id", UUID.class)).thenReturn(ACTOR_ID);
        when(rs.getString("resource_type")).thenReturn("settings");
        when(rs.getString("resource_label")).thenReturn("s1");

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            handler.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        List<AuditLogRepository.Row> collected = new ArrayList<>();
        repository.stream(empty, collected::add);
        assertThat(collected).hasSize(1);
        assertThat(collected.get(0).id()).isEqualTo(ROW_ID);
    }
}
