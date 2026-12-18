package com.flowcortex.user.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.api.ActivityCursor;
import com.flowcortex.user.api.UserActivityItem;
import com.flowcortex.user.application.AuthRetentionProperties;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class AuthActivitySourceTest {

    private static final Instant NOW = Instant.parse("2026-11-24T10:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final AuthActivitySource source = new AuthActivitySource(jdbc,
            new AuthRetentionProperties(Duration.ofDays(30)), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void sourceNameIsAuth() {
        assertThat(source.source()).isEqualTo("auth");
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageQueriesWithinRetentionWindowAndMapsRows() throws SQLException {
        UUID accountId = UUID.randomUUID();
        UUID rowId = UUID.randomUUID();
        Instant occurredAt = NOW.minusSeconds(120);

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        ActivityCursor cursor = new ActivityCursor(NOW.minusSeconds(60), "auth", UUID.randomUUID());
        source.page(accountId, cursor, 15);

        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        ArgumentCaptor<RowMapper<UserActivityItem>> mapperCaptor = ArgumentCaptor.forClass(RowMapper.class);
        verify(jdbc).query(anyString(), paramsCaptor.capture(), mapperCaptor.capture());

        assertThat(paramsCaptor.getValue().getValue("id")).isEqualTo(accountId);
        assertThat(paramsCaptor.getValue().getValue("floor"))
                .isEqualTo(Timestamp.from(NOW.minus(Duration.ofDays(30))));
        assertThat(paramsCaptor.getValue().getValue("limit")).isEqualTo(15);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(rowId);
        when(rs.getString("type")).thenReturn("LOGIN");
        when(rs.getTimestamp("occurred_at")).thenReturn(Timestamp.from(occurredAt));

        UserActivityItem item = mapperCaptor.getValue().mapRow(rs, 0);
        assertThat(item.id()).isEqualTo(rowId);
        assertThat(item.source()).isEqualTo("auth");
        assertThat(item.action()).isEqualTo("auth.login");
        assertThat(item.actorType()).isEqualTo(UserActivityItem.ACTOR_USER);
        assertThat(item.occurredAt()).isEqualTo(occurredAt);
    }
}
