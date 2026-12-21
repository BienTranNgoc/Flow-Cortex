package com.flowcortex.llm.ark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.ark.ArkFileLedger.Entry;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class ArkFileLedgerTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ArkFileLedger ledger = new ArkFileLedger(jdbc);

    @Test
    void recordInsertsIdempotentlyAndRemoveDeletes() {
        Instant expireAt = Instant.parse("2026-12-10T12:00:00Z");

        ledger.record("file-1", expireAt);
        ledger.remove("file-1");

        verify(jdbc).update(anyString(), eq("file-1"), eq(Timestamp.from(expireAt)));
        verify(jdbc).update("DELETE FROM llm_ark_file_cleanup WHERE file_id = ?", "file-1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void oldestMapsResultSetRowsToEntries() throws Exception {
        Instant expireAt = Instant.parse("2026-12-10T12:00:00Z");
        when(jdbc.query(anyString(), any(RowMapper.class), eq(10))).thenAnswer(call -> {
            RowMapper<Entry> mapper = call.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("file_id")).thenReturn("file-42");
            when(rs.getTimestamp("expire_at")).thenReturn(Timestamp.from(expireAt));
            return List.of(mapper.mapRow(rs, 0));
        });

        List<Entry> entries = ledger.oldest(10);

        assertThat(entries).containsExactly(new Entry("file-42", expireAt));
    }
}
