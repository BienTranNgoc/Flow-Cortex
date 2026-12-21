package com.flowcortex.onboarding.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.onboarding.domain.Answer;
import com.flowcortex.onboarding.domain.ProgressPatch;
import com.flowcortex.onboarding.domain.QuizRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class OnboardingRepositoryTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-11-10T09:00:00Z");

    private final UUID userId = UUID.randomUUID();
    private NamedParameterJdbcTemplate jdbc;
    private OnboardingRepository repository;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        repository = new OnboardingRepository(jdbc);
    }

    @Test
    void ensureRowInsertsWithConflictDoNothing() {
        repository.ensureRow(userId, NOW);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(sql.capture(), params.capture());
        assertThat(sql.getValue()).contains("INSERT INTO user_onboarding").contains("ON CONFLICT (user_id) DO NOTHING");
        assertThat(params.getValue().getValue("userId")).isEqualTo(userId);
        assertThat(params.getValue().getValue("now")).isEqualTo(Timestamp.from(NOW));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findMapsPopulatedRow() throws SQLException {
        Instant completedAt = Instant.parse("2026-11-10T08:00:00Z");
        Instant builderCompletedAt = Instant.parse("2026-11-10T08:30:00Z");
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("purposes")).thenReturn("[\"automation\"]");
        when(rs.getString("source")).thenReturn("google");
        when(rs.getString("ai_level")).thenReturn("tried");
        when(rs.getString("industries")).thenReturn("[\"tech\"]");
        when(rs.getString("content_types")).thenReturn("[\"text\"]");
        when(rs.getString("usage_type")).thenReturn("team");
        when(rs.getTimestamp("completed_at")).thenReturn(Timestamp.from(completedAt));
        when(rs.getString("progress")).thenReturn("{\"v\":2,\"step\":\"quiz\"}");
        when(rs.getString("builder_state")).thenReturn("{\"step\":1}");
        when(rs.getTimestamp("builder_completed_at")).thenReturn(Timestamp.from(builderCompletedAt));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<OnboardingRecord> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });

        Optional<OnboardingRecord> found = repository.find(userId);

        assertThat(found).isPresent();
        OnboardingRecord record = found.get();
        assertThat(record.answers().purposes()).containsExactly("automation");
        assertThat(record.answers().source()).isEqualTo("google");
        assertThat(record.answers().aiLevel()).isEqualTo("tried");
        assertThat(record.answers().industries()).containsExactly("tech");
        assertThat(record.answers().contentTypes()).containsExactly("text");
        assertThat(record.answers().usageType()).isEqualTo("team");
        assertThat(record.completedAt()).isEqualTo(completedAt);
        assertThat(record.progress().get("step").asString()).isEqualTo("quiz");
        assertThat(record.builderState().get("step").intValue()).isEqualTo(1);
        assertThat(record.builderCompletedAt()).isEqualTo(builderCompletedAt);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findForUpdateAppendsLockAndHandlesNullColumns() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("progress")).thenReturn("{}");
        when(rs.getString("builder_state")).thenReturn("{}");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        when(jdbc.query(sql.capture(), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<OnboardingRecord> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });

        Optional<OnboardingRecord> found = repository.findForUpdate(userId);

        assertThat(sql.getValue()).endsWith(" FOR UPDATE");
        assertThat(found).isPresent();
        assertThat(found.get().answers().purposes()).isNull();
        assertThat(found.get().answers().industries()).isNull();
        assertThat(found.get().answers().contentTypes()).isNull();
        assertThat(found.get().completedAt()).isNull();
        assertThat(found.get().builderCompletedAt()).isNull();
    }

    @Test
    void updateAnswersSkipsDatabaseWhenAllFieldsAbsent() {
        QuizRequest empty = new QuizRequest(Answer.absent(), Answer.absent(), Answer.absent(), Answer.absent(),
                Answer.absent(), Answer.absent(), false, false);

        repository.updateAnswers(userId, empty, NOW);

        verify(jdbc, never()).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void updateAnswersHandlesValuesAndSkippedFields() {
        QuizRequest request = new QuizRequest(
                Answer.value(List.of("automation")),
                Answer.value("google"),
                Answer.skipped(),
                Answer.skipped(),
                Answer.absent(),
                Answer.value("team"),
                false, false);

        repository.updateAnswers(userId, request, NOW);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(sql.capture(), params.capture());
        assertThat(sql.getValue())
                .contains("source = :source")
                .contains("ai_level = NULL")
                .contains("usage_type = :usageType")
                .contains("purposes = CAST(:purposes AS jsonb)")
                .contains("industries = NULL")
                .contains("updated_at = :now")
                .doesNotContain("content_types");
        assertThat(params.getValue().getValue("source")).isEqualTo("google");
        assertThat(params.getValue().getValue("usageType")).isEqualTo("team");
        assertThat(params.getValue().getValue("purposes")).isEqualTo("[\"automation\"]");
    }

    @Test
    void markCompletedReturnsStoredTimestampAsInstant() {
        Instant earlier = Instant.parse("2026-11-10T07:00:00Z");
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Timestamp.class)))
                .thenReturn(Timestamp.from(earlier));

        assertThat(repository.markCompleted(userId, NOW)).isEqualTo(earlier);
    }

    @Test
    @SuppressWarnings("unchecked")
    void writeProgressMapsReturnedJsonAndHandlesEmptyResult() throws SQLException {
        ProgressPatch patch = new ProgressPatch("quiz", 2, false, true);
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("progress")).thenReturn("{\"v\":2,\"step\":\"quiz\"}");

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<String> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });

        Optional<ObjectNode> written = repository.writeProgress(userId, patch, true, false, NOW);
        assertThat(written).isPresent();
        assertThat(written.get().get("step").asString()).isEqualTo("quiz");

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
        assertThat(repository.writeProgress(userId, patch, false, true, NOW)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void readProgressReturnsEmptyObjectWhenNoRowExists() {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());

        assertThat(repository.readProgress(userId)).isEqualTo(JSON.createObjectNode());
    }

    @Test
    void resetAndWriteBuilderStateExecuteUpdates() {
        repository.reset(userId, NOW);
        ObjectNode state = JSON.createObjectNode().put("step", 2);
        repository.writeBuilderState(userId, state, NOW);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), any(SqlParameterSource.class));
        assertThat(sql.getAllValues().get(0)).contains("completed_at = NULL").contains("progress = '{}'::jsonb");
        assertThat(sql.getAllValues().get(1)).contains("builder_state = CAST(:state AS jsonb)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void completeBuilderReturnsUpdatedRowOrThrowsWhenMissing() throws SQLException {
        ObjectNode state = JSON.createObjectNode().put("reason", "finished");
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("progress")).thenReturn("{}");
        when(rs.getString("builder_state")).thenReturn("{\"reason\":\"finished\"}");
        when(rs.getTimestamp("builder_completed_at")).thenReturn(Timestamp.from(NOW));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<OnboardingRecord> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });

        OnboardingRecord completed = repository.completeBuilder(userId, state, NOW);
        assertThat(completed.builderCompletedAt()).isEqualTo(NOW);
        assertThat(completed.builderState().get("reason").asString()).isEqualTo("finished");

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
        assertThatThrownBy(() -> repository.completeBuilder(userId, state, NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(userId.toString());
    }
}
