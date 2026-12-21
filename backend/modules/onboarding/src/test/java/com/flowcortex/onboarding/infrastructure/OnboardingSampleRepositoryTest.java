package com.flowcortex.onboarding.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.onboarding.domain.SampleTranslations.Translation;
import com.flowcortex.onboarding.domain.StoredSample;
import com.flowcortex.onboarding.infrastructure.OnboardingSampleRepository.Row;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class OnboardingSampleRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-11-10T09:00:00Z");

    private NamedParameterJdbcTemplate jdbc;
    private JdbcTemplate plainJdbc;
    private OnboardingSampleRepository repository;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        plainJdbc = mock(JdbcTemplate.class);
        when(jdbc.getJdbcTemplate()).thenReturn(plainJdbc);
        repository = new OnboardingSampleRepository(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void readMapsPopulatedAndUnsetRows() throws SQLException {
        UUID workflowId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        ResultSet populated = mock(ResultSet.class);
        when(populated.getObject("workflow_id", UUID.class)).thenReturn(workflowId);
        when(populated.getString("sample_input")).thenReturn("Hello");
        when(populated.getString("source_locale")).thenReturn("en");
        when(populated.getObject("updated_by", UUID.class)).thenReturn(adminId);
        when(populated.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));

        when(plainJdbc.queryForObject(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<Row> mapper = inv.getArgument(1);
            return mapper.mapRow(populated, 0);
        });

        Row row = repository.read();
        assertThat(row.sample()).isEqualTo(new StoredSample(workflowId, "Hello", "en"));
        assertThat(row.updatedBy()).isEqualTo(adminId);
        assertThat(row.updatedAt()).isEqualTo(NOW);

        ResultSet empty = mock(ResultSet.class);
        when(empty.getObject("workflow_id", UUID.class)).thenReturn(null);
        when(empty.getObject("updated_by", UUID.class)).thenReturn(null);
        when(empty.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));

        when(plainJdbc.queryForObject(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<Row> mapper = inv.getArgument(1);
            return mapper.mapRow(empty, 0);
        });

        Row cleared = repository.read();
        assertThat(cleared.sample()).isNull();
        assertThat(cleared.updatedBy()).isNull();
    }

    @Test
    void writePersistsSampleOrClearsFieldsWhenNull() {
        UUID adminId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        StoredSample sample = new StoredSample(workflowId, "Input", "vi");

        repository.write(sample, adminId, NOW);
        repository.write(null, adminId, NOW);

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(anyString(), params.capture());
        MapSqlParameterSource setParams = params.getAllValues().get(0);
        assertThat(setParams.getValue("workflowId")).isEqualTo(workflowId);
        assertThat(setParams.getValue("input")).isEqualTo("Input");
        assertThat(setParams.getValue("locale")).isEqualTo("vi");

        MapSqlParameterSource clearParams = params.getAllValues().get(1);
        assertThat(clearParams.getValue("workflowId")).isNull();
        assertThat(clearParams.getValue("input")).isNull();
        assertThat(clearParams.getValue("locale")).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void translationsTrimsSourceHash() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("source_hash")).thenReturn("abc123   ");
        when(rs.getString("locale")).thenReturn("en");
        when(rs.getString("input")).thenReturn("Translated");

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<Translation> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });

        assertThat(repository.translations("abc123"))
                .containsExactly(new Translation("abc123", "en", "Translated"));
    }

    @Test
    void upsertAndDeleteTranslationExecuteUpdates() {
        UUID adminId = UUID.randomUUID();

        repository.upsertTranslation("hash", "en", "Input", adminId, NOW);
        repository.deleteTranslation("hash", "en");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), any(SqlParameterSource.class));
        assertThat(sql.getAllValues().get(0)).contains("INSERT INTO onboarding_sample_translation");
        assertThat(sql.getAllValues().get(1)).contains("DELETE FROM onboarding_sample_translation");
    }
}
