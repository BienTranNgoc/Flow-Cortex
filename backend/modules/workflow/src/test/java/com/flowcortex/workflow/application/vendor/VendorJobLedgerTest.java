package com.flowcortex.workflow.application.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.VendorTaskReport;
import com.flowcortex.media.api.provider.VendorLedger;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Savepoint;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class VendorJobLedgerTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final UUID RUN_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID STEP_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private NamedParameterJdbcTemplate jdbc;
    private JdbcOperations jdbcOps;
    private Connection connection;
    private Savepoint savepoint;
    private VendorJobLedger ledger;

    @BeforeEach
    void setUp() throws Exception {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        jdbcOps = mock(JdbcOperations.class);
        connection = mock(Connection.class);
        savepoint = mock(Savepoint.class);
        when(jdbc.getJdbcOperations()).thenReturn(jdbcOps);
        when(connection.setSavepoint()).thenReturn(savepoint);
        when(jdbcOps.execute(any(ConnectionCallback.class))).thenAnswer(inv -> {
            ConnectionCallback<?> callback = inv.getArgument(0);
            return callback.doInConnection(connection);
        });
        ledger = new VendorJobLedger(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimCandidatesSortsOwnFirstThenCreatedAtThenIdAndParsesHandles() throws Exception {
        UUID idA = UUID.fromString("00000000-0000-0000-0000-000000000010");
        UUID idB = UUID.fromString("00000000-0000-0000-0000-000000000020");
        UUID idOwn = UUID.fromString("00000000-0000-0000-0000-000000000030");

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<Object> mapper = inv.getArgument(2);
            ResultSet rs1 = mockRow(1, NOW.minusSeconds(10), idB, "kling", "v2", "fp1", "job-b", "not-json");
            ResultSet rs2 = mockRow(0, NOW, idOwn, "kling", "v2", "fp2", "job-own", "{\"poll\":\"/tasks/1\"}");
            ResultSet rs3 = mockRow(1, NOW.minusSeconds(10), idA, "kling", "v2", "fp3", "job-a", "{}");
            return List.of(mapper.mapRow(rs1, 0), mapper.mapRow(rs2, 1), mapper.mapRow(rs3, 2));
        });

        List<VendorLedger.Candidate> candidates = ledger.claimCandidates(RUN_ID, STEP_ID, "generate_video", "rk");

        assertThat(candidates).extracting(VendorLedger.Candidate::vendorTaskId).containsExactly(idOwn, idA, idB);
        assertThat(candidates.get(0).handle()).containsEntry("poll", "/tasks/1");
        assertThat(candidates.get(2).handle()).isEmpty();
        verify(connection).releaseSavepoint(savepoint);
    }

    @Test
    void claimCandidatesReturnsEmptyWhenSavepointYieldsNull() {
        when(jdbcOps.execute(any(ConnectionCallback.class))).thenReturn(null);

        assertThat(ledger.claimCandidates(RUN_ID, STEP_ID, "generate_video", "rk")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimCandidatesRollsBackSavepointOnDataAccessException() throws Exception {
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        List<VendorLedger.Candidate> candidates = ledger.claimCandidates(RUN_ID, STEP_ID, "generate_video", "rk");

        assertThat(candidates).isEmpty();
        verify(connection).rollback(savepoint);
    }

    @Test
    void recordRetiresOwnSlotAndInsertsNewRow() {
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1, 1);
        VendorTaskReport report = new VendorTaskReport(null, "kling", "v2", "rk", "fp", "job-1",
                Map.of("url", "https://example.test"), VendorTaskReport.Status.RUNNING, NOW.minusSeconds(5));

        ledger.record(RUN_ID, STEP_ID, report);

        ArgumentCaptor<MapSqlParameterSource> captor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(anyString(), captor.capture());
        assertThat(captor.getAllValues().get(1).getValue("handle")).isEqualTo("{\"url\":\"https://example.test\"}");
    }

    @Test
    void recordHandlesDuplicateInsertAndNullHandle() {
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(0, 0);
        VendorTaskReport report = new VendorTaskReport(null, "kling", "v2", "rk", "fp", "job-1",
                null, VendorTaskReport.Status.RUNNING, NOW);

        ledger.record(RUN_ID, STEP_ID, report);

        ArgumentCaptor<MapSqlParameterSource> captor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(anyString(), captor.capture());
        assertThat(captor.getAllValues().get(1).getValue("handle")).isEqualTo("{}");
    }

    @Test
    void recordThrowsWhenHandleIsNotSerializable() {
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(0);
        VendorTaskReport report = new VendorTaskReport(null, "kling", "v2", "rk", "fp", "job-1",
                Map.of("bad", new Object()), VendorTaskReport.Status.RUNNING, NOW);

        assertThatThrownBy(() -> ledger.record(RUN_ID, STEP_ID, report))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not serializable");
    }

    @Test
    void markUpdatesLedgerRowStatus() {
        UUID taskId = UUID.randomUUID();
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        ledger.mark(RUN_ID, STEP_ID, taskId, VendorTaskReport.Status.FAILED);

        ArgumentCaptor<MapSqlParameterSource> captor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), captor.capture());
        assertThat(captor.getValue().getValue("id")).isEqualTo(taskId);
        assertThat(captor.getValue().getValue("status")).isEqualTo("failed");
    }

    @Test
    void markByJobUpdatesByVendorAndVendorJobId() {
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        ledger.markByJob(RUN_ID, STEP_ID, "kling", "job-9", VendorTaskReport.Status.EXPIRED);

        ArgumentCaptor<MapSqlParameterSource> captor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), captor.capture());
        assertThat(captor.getValue().getValue("vendor")).isEqualTo("kling");
        assertThat(captor.getValue().getValue("vendorJobId")).isEqualTo("job-9");
        assertThat(captor.getValue().getValue("status")).isEqualTo("expired");
    }

    @Test
    void consumeIgnoresNullOrMissingVendorJobFields() {
        ledger.consume(RUN_ID, STEP_ID, "generate_video", null);
        ledger.consume(RUN_ID, STEP_ID, "generate_video", Map.of("provider", "   ", "providerTaskId", "job-1"));
        ledger.consume(RUN_ID, STEP_ID, "generate_video", Map.of("provider", 42, "providerTaskId", "job-1"));
        ledger.consume(RUN_ID, STEP_ID, "generate_video", Map.of("provider", "kling"));
        ledger.consume(RUN_ID, STEP_ID, "generate_video", Map.of("provider", "kling", "providerTaskId", ""));

        verifyNoInteractions(jdbc);
    }

    @Test
    void consumeWithoutRequestKeyUpdatesExistingRow() {
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1, 0);

        ledger.consume(RUN_ID, STEP_ID, "generate_video",
                Map.of("provider", "kling", "providerTaskId", "job-1"));
        ledger.consume(RUN_ID, STEP_ID, "generate_video",
                Map.of("provider", "kling", "providerTaskId", "job-2"));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sqlCaptor.capture(), any(MapSqlParameterSource.class));
        assertThat(sqlCaptor.getAllValues().get(0)).contains("UPDATE vendor_task SET consumed_at");
    }

    @Test
    void consumeWithRequestKeyUpsertsRow() {
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);
        Map<String, Object> data = new HashMap<>();
        data.put("provider", "kling");
        data.put("providerTaskId", "job-3");
        data.put("requestKey", "rk-1");
        data.put("fingerprint", "fp-1");
        data.put("model", "kling-v2");

        ledger.consume(RUN_ID, STEP_ID, "generate_video", data);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(sqlCaptor.capture(), paramCaptor.capture());
        assertThat(sqlCaptor.getValue()).contains("INSERT INTO vendor_task");
        assertThat(paramCaptor.getValue().getValue("requestKey")).isEqualTo("rk-1");
        assertThat(paramCaptor.getValue().getValue("model")).isEqualTo("kling-v2");
    }

    private static ResultSet mockRow(int own, Instant createdAt, UUID id, String vendor, String model,
            String fingerprint, String vendorJobId, String handle) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("own")).thenReturn(own);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("vendor")).thenReturn(vendor);
        when(rs.getString("model")).thenReturn(model);
        when(rs.getString("fingerprint")).thenReturn(fingerprint);
        when(rs.getString("vendor_job_id")).thenReturn(vendorJobId);
        when(rs.getString("handle")).thenReturn(handle);
        return rs;
    }
}
