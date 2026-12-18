package com.flowcortex.notification.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.notification.application.Audience;
import com.flowcortex.notification.infrastructure.NotificationRepository.NotificationRow;
import com.flowcortex.notification.infrastructure.NotificationRepository.RowPage;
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

class NotificationRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-11-11T09:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final NotificationRepository repository = new NotificationRepository(jdbc);
    private final UUID userId = UUID.randomUUID();

    @Test
    void insertSerializesArgsAndReturnsAffectedRows() {
        NotificationRequested request = new NotificationRequested(UUID.randomUUID(), userId, "welcome",
                "notification.welcome.title", "notification.welcome.body", List.of("Alex", 2), "/workflows");
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        int inserted = repository.insert(request, NOW);

        assertThat(inserted).isEqualTo(1);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), params.capture());
        assertThat(params.getValue().getValue("args")).isEqualTo("[\"Alex\",2]");
        assertThat(params.getValue().getValue("now")).isEqualTo(Timestamp.from(NOW));
    }

    @Test
    void trimDeletesExcessForAudience() {
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(3);

        int deleted = repository.trim(userId, Audience.MEMBER, 500);

        assertThat(deleted).isEqualTo(3);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), params.capture());
        assertThat(params.getValue().getValue("cap")).isEqualTo(500);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageReturnsHasMoreTrueWhenExtraRowExistsAndMapsRows() throws SQLException {
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        ResultSet rs1 = mockResultSet(id1, Timestamp.from(NOW), Timestamp.from(NOW));
        ResultSet rs2 = mockResultSet(id2, null, Timestamp.from(NOW));
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    RowMapper<NotificationRow> mapper = invocation.getArgument(2);
                    return List.of(mapper.mapRow(rs1, 0), mapper.mapRow(rs2, 1));
                });

        RowPage page = repository.page(userId, Audience.MEMBER, true, 0, 1);

        assertThat(page.hasMore()).isTrue();
        assertThat(page.rows()).hasSize(1);
        assertThat(page.rows().getFirst().id()).isEqualTo(id1);
        assertThat(page.rows().getFirst().readAt()).isEqualTo(NOW);
        assertThat(page.rows().getFirst().args()).containsExactly("Alex", 2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageReturnsHasMoreFalseAndAllRowsWhenWithinLimit() throws SQLException {
        UUID id = UUID.randomUUID();
        ResultSet rs = mockResultSet(id, null, Timestamp.from(NOW));
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    RowMapper<NotificationRow> mapper = invocation.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        RowPage page = repository.page(userId, Audience.ADMIN, false, 0, 5);

        assertThat(page.hasMore()).isFalse();
        assertThat(page.rows()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(id);
            assertThat(row.readAt()).isNull();
        });
    }

    @Test
    void unreadCountHandlesNullAndNonNull() {
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(null, 4L);

        assertThat(repository.unreadCount(userId, Audience.MEMBER)).isZero();
        assertThat(repository.unreadCount(userId, Audience.MEMBER)).isEqualTo(4L);
    }

    @Test
    void markReadAndMarkAllReadDelegateToJdbc() {
        UUID id = UUID.randomUUID();
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1, 2);

        assertThat(repository.markRead(id, userId, NOW)).isEqualTo(1);
        assertThat(repository.markAllRead(userId, Audience.MEMBER, NOW)).isEqualTo(2);
    }

    @Test
    void existsChecksNullZeroAndPositiveCount() {
        UUID id = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class)))
                .thenReturn(null, 0, 1);

        assertThat(repository.exists(id, userId)).isFalse();
        assertThat(repository.exists(id, userId)).isFalse();
        assertThat(repository.exists(id, userId)).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void inAppEnabledDefaultsToTrueAndReadsStoredFlag() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getBoolean("in_app")).thenReturn(false);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of())
                .thenAnswer(invocation -> {
                    RowMapper<Boolean> mapper = invocation.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        assertThat(repository.inAppEnabled(userId)).isTrue();
        assertThat(repository.inAppEnabled(userId)).isFalse();
    }

    private static ResultSet mockResultSet(UUID id, Timestamp readAt, Timestamp createdAt) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("type")).thenReturn("welcome");
        when(rs.getString("title_code")).thenReturn("notification.welcome.title");
        when(rs.getString("body_code")).thenReturn("notification.welcome.body");
        when(rs.getString("args")).thenReturn("[\"Alex\",2]");
        when(rs.getString("link")).thenReturn("/workflows");
        when(rs.getTimestamp("read_at")).thenReturn(readAt);
        when(rs.getTimestamp("created_at")).thenReturn(createdAt);
        return rs;
    }
}
