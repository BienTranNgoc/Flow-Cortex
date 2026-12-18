package com.flowcortex.notification.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

class PreferencesRepositoryTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final PreferencesRepository repository = new PreferencesRepository(jdbc);
    private final UUID userId = UUID.randomUUID();

    @Test
    @SuppressWarnings("unchecked")
    void inAppDefaultsToTrueWhenNoRowExists() {
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());

        assertThat(repository.inApp(userId)).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void inAppReadsStoredBooleanThroughRowMapper() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getBoolean("in_app")).thenReturn(false);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(invocation -> {
                    RowMapper<Boolean> mapper = invocation.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        assertThat(repository.inApp(userId)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void inAppReturnsTrueWhenStoredRowIsTrue() {
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(true));

        assertThat(repository.inApp(userId)).isTrue();
    }

    @Test
    void setInAppInsertsIfMissingAndUpdates() {
        Instant now = Instant.parse("2026-11-11T09:00:00Z");

        repository.setInApp(userId, false, now);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, times(2)).update(sqlCaptor.capture(), paramsCaptor.capture());

        assertThat(sqlCaptor.getAllValues().get(0)).contains("INSERT INTO notification_preference");
        assertThat(sqlCaptor.getAllValues().get(1)).contains("UPDATE notification_preference");
        MapSqlParameterSource params = paramsCaptor.getAllValues().get(1);
        assertThat(params.getValue("user")).isEqualTo(userId);
        assertThat(params.getValue("inApp")).isEqualTo(false);
        assertThat(params.getValue("now")).isEqualTo(Timestamp.from(now));
    }
}
