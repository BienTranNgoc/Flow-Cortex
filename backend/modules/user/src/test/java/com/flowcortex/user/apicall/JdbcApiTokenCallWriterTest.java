package com.flowcortex.user.apicall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.apicall.ApiTokenCall.Outcome;
import com.flowcortex.user.apicall.JdbcApiTokenCallWriter.DayCounts;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class JdbcApiTokenCallWriterTest {

    private static final Instant NOW = Instant.parse("2026-11-15T12:00:00Z");
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID TOKEN_ID = UUID.randomUUID();

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final JdbcApiTokenCallWriter writer = new JdbcApiTokenCallWriter(jdbc, tx);

    @BeforeEach
    void stubTransaction() {
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    @Test
    void writeInsertsCallRow() {
        ApiTokenCall call = new ApiTokenCall(USER_ID, TOKEN_ID, "POST", "/api/v1/workflows",
                Outcome.OK, 201, null, 12L, NOW);

        writer.write(call);

        verify(jdbc).update(anyString(), any(UUID.class), eq(USER_ID), eq(TOKEN_ID), eq("POST"),
                eq("/api/v1/workflows"), eq("ok"), eq(201), eq(null), eq(12), eq(Timestamp.from(NOW)));
    }

    @Test
    void writeSwallowsJdbcFailure() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("db down"));
        ApiTokenCall call = new ApiTokenCall(USER_ID, TOKEN_ID, "POST", "/api/v1/workflows",
                Outcome.ERROR, 500, "internal", 5L, NOW);

        assertThatCode(() -> writer.write(call)).doesNotThrowAnyException();
    }

    @SuppressWarnings("unchecked")
    @Test
    void countSinceMapsTotalAndWorkflowCreates() throws SQLException {
        ArgumentCaptor<RowMapper<DayCounts>> mapperCaptor = ArgumentCaptor.forClass(RowMapper.class);
        when(jdbc.queryForObject(anyString(), mapperCaptor.capture(), eq(ApiTokenCallRoute.WORKFLOWS_PATH),
                eq(USER_ID), eq(Timestamp.from(NOW)))).thenReturn(new DayCounts(15L, 4L));

        DayCounts counts = writer.countSince(USER_ID, NOW);
        assertThat(counts).isEqualTo(new DayCounts(15L, 4L));

        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong(1)).thenReturn(15L);
        when(rs.getLong(2)).thenReturn(4L);
        assertThat(mapperCaptor.getValue().mapRow(rs, 0)).isEqualTo(new DayCounts(15L, 4L));
    }
}
