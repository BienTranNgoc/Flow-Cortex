package com.flowcortex.user.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.api.ActivityCursor;
import com.flowcortex.user.api.UserActivityItem;
import com.flowcortex.user.pii.PiiMask;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class AdminActionActivitySourceTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final AdminActionActivitySource source = new AdminActionActivitySource(jdbc);

    @Test
    void sourceNameIsAdminAction() {
        assertThat(source.source()).isEqualTo("admin_action");
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageQueriesWithoutCursorAndMapsUserAndAdminAccountRows() throws SQLException {
        UUID accountId = UUID.randomUUID();
        UUID rowId = UUID.randomUUID();
        Instant occurredAt = Instant.parse("2026-11-24T10:00:00Z");

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        source.page(accountId, null, 25);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        ArgumentCaptor<RowMapper<UserActivityItem>> mapperCaptor = ArgumentCaptor.forClass(RowMapper.class);
        verify(jdbc).query(sqlCaptor.capture(), paramsCaptor.capture(), mapperCaptor.capture());

        assertThat(sqlCaptor.getValue()).contains("admin_audit_event");
        assertThat(paramsCaptor.getValue().getValue("id")).isEqualTo(accountId.toString());
        assertThat(paramsCaptor.getValue().getValue("limit")).isEqualTo(25);

        RowMapper<UserActivityItem> mapper = mapperCaptor.getValue();

        ResultSet userRs = mock(ResultSet.class);
        when(userRs.getObject("id", UUID.class)).thenReturn(rowId);
        when(userRs.getString("action")).thenReturn("user.suspend");
        when(userRs.getString("actor_name")).thenReturn("Alice");
        when(userRs.getString("resource_type")).thenReturn("user");
        when(userRs.getString("resource_id")).thenReturn(accountId.toString());
        when(userRs.getString("resource_label")).thenReturn("user@example.com");
        when(userRs.getString("status")).thenReturn("success");
        when(userRs.getTimestamp("occurred_at")).thenReturn(Timestamp.from(occurredAt));

        UserActivityItem userItem = mapper.mapRow(userRs, 0);
        assertThat(userItem.id()).isEqualTo(rowId);
        assertThat(userItem.source()).isEqualTo("admin_action");
        assertThat(userItem.actorType()).isEqualTo(UserActivityItem.ACTOR_ADMIN);
        assertThat(userItem.actorLabel()).isEqualTo("Alice");
        assertThat(userItem.objectLabel()).isEqualTo(PiiMask.label("user@example.com"));

        ResultSet adminRs = mock(ResultSet.class);
        when(adminRs.getObject("id", UUID.class)).thenReturn(rowId);
        when(adminRs.getString("action")).thenReturn("role.grant");
        when(adminRs.getString("actor_name")).thenReturn(null);
        when(adminRs.getString("actor_email")).thenReturn("admin@example.com");
        when(adminRs.getString("resource_type")).thenReturn("admin_account");
        when(adminRs.getString("resource_id")).thenReturn(accountId.toString());
        when(adminRs.getString("resource_label")).thenReturn("admin-label");
        when(adminRs.getString("status")).thenReturn("success");
        when(adminRs.getTimestamp("occurred_at")).thenReturn(Timestamp.from(occurredAt));

        UserActivityItem adminItem = mapper.mapRow(adminRs, 1);
        assertThat(adminItem.actorLabel()).isEqualTo("admin@example.com");
        assertThat(adminItem.objectLabel()).isEqualTo("admin-label");
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageWithCursorIncludesCursorBound() {
        UUID accountId = UUID.randomUUID();
        ActivityCursor cursor = new ActivityCursor(Instant.parse("2026-11-24T10:00:00Z"), "admin_action",
                UUID.randomUUID());
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        source.page(accountId, cursor, 10);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        assertThat(sqlCaptor.getValue()).contains("occurred_at");
    }
}
