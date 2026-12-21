package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.support.request.SlaAlertRepository.SlaCuts;
import com.flowcortex.support.request.SlaAlertRepository.SlaRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class SlaAlertRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");
    private static final SlaThresholds THRESHOLDS = new SlaThresholds(24, 18, 5, 3);

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final SlaAlertRepository repository = new SlaAlertRepository(jdbc);

    @Test
    void slaCutsComputesStaleCutsOneFreshWindowEarlier() {
        SlaCuts cuts = SlaCuts.at(NOW, THRESHOLDS);

        assertThat(cuts.newCut()).isEqualTo(NOW.minus(THRESHOLDS.newLimit()));
        assertThat(cuts.newWarnCut()).isEqualTo(NOW.minus(THRESHOLDS.newWarnCut()));
        assertThat(cuts.inProgressCut()).isEqualTo(NOW.minus(THRESHOLDS.inProgressLimit()));
        assertThat(cuts.inProgressWarnCut()).isEqualTo(NOW.minus(THRESHOLDS.inProgressWarnCut()));
        assertThat(cuts.newStaleCut()).isEqualTo(cuts.newCut().minus(SlaAlerts.FRESH_WINDOW));
        assertThat(cuts.newWarnStaleCut()).isEqualTo(cuts.newWarnCut().minus(SlaAlerts.FRESH_WINDOW));
        assertThat(cuts.inProgressStaleCut()).isEqualTo(cuts.inProgressCut().minus(SlaAlerts.FRESH_WINDOW));
        assertThat(cuts.inProgressWarnStaleCut()).isEqualTo(cuts.inProgressWarnCut().minus(SlaAlerts.FRESH_WINDOW));
    }

    @Test
    @SuppressWarnings("unchecked")
    void candidatesMapsSlaRows() throws Exception {
        UUID id = UUID.randomUUID();
        UUID assignee = UUID.randomUUID();
        ResultSet rs = rowResultSet(id, 9L, "Need help", "new", assignee, NOW);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<SlaRow>) inv.getArgument(2)).mapRow(rs, 0)));

        List<SlaRow> rows = repository.candidates(SlaCuts.at(NOW, THRESHOLDS), 50);

        assertThat(rows).containsExactly(new SlaRow(id, 9L, "Need help", RequestStatus.NEW, assignee, NOW));
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimReturnsOnlyLevelsInserted() throws Exception {
        UUID id = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("level")).thenReturn("overdue");
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<String>) inv.getArgument(2)).mapRow(rs, 0)))
                .thenReturn(List.of());

        List<SlaLevel> claimed = repository.claim(id, List.of(SlaLevel.OVERDUE, SlaLevel.DUE_SOON), NOW, null);

        assertThat(claimed).containsExactly(SlaLevel.OVERDUE);
    }

    @Test
    @SuppressWarnings("unchecked")
    void lockUnchangedReturnsRowOnlyWhenStatusAssigneeAndActivityMatch() throws Exception {
        UUID id = UUID.randomUUID();
        UUID assignee = UUID.randomUUID();
        SlaRow planned = new SlaRow(id, 5L, "Sub", RequestStatus.IN_PROGRESS, assignee, NOW);

        ResultSet same = rowResultSet(id, 5L, "Sub", "in_progress", assignee, NOW);
        ResultSet diffStatus = rowResultSet(id, 5L, "Sub", "resolved", assignee, NOW);
        ResultSet diffAssignee = rowResultSet(id, 5L, "Sub", "in_progress", UUID.randomUUID(), NOW);
        ResultSet diffTime = rowResultSet(id, 5L, "Sub", "in_progress", assignee, NOW.plusSeconds(10));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<SlaRow>) inv.getArgument(2)).mapRow(same, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<SlaRow>) inv.getArgument(2)).mapRow(diffStatus, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<SlaRow>) inv.getArgument(2)).mapRow(diffAssignee, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<SlaRow>) inv.getArgument(2)).mapRow(diffTime, 0)))
                .thenReturn(List.of());

        assertThat(repository.lockUnchanged(planned)).contains(planned);
        assertThat(repository.lockUnchanged(planned)).isEmpty();
        assertThat(repository.lockUnchanged(planned)).isEmpty();
        assertThat(repository.lockUnchanged(planned)).isEmpty();
        assertThat(repository.lockUnchanged(planned)).isEmpty();
    }

    @Test
    void pruneBeforeDeletesOldAlerts() {
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(12);

        assertThat(repository.pruneBefore(NOW)).isEqualTo(12);
    }

    private static ResultSet rowResultSet(UUID id, long number, String subject, String status, UUID assignee,
            Instant activity) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getLong("number")).thenReturn(number);
        when(rs.getString("subject")).thenReturn(subject);
        when(rs.getString("status")).thenReturn(status);
        when(rs.getObject("assignee_id", UUID.class)).thenReturn(assignee);
        when(rs.getTimestamp("last_activity_at")).thenReturn(Timestamp.from(activity));
        return rs;
    }
}
