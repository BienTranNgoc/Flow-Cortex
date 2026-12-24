package com.flowcortex.settings.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.infrastructure.AuthLookStore.Period;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class AuthLookStoreTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AuthLookStore store = new AuthLookStore(jdbc);

    private final Instant start = Instant.parse("2026-12-24T00:00:00Z");
    private final Instant end = Instant.parse("2027-01-02T00:00:00Z");
    private final Period period = new Period(UUID.randomUUID(), "christmas", start, end, 3, UUID.randomUUID(), start);

    @Test
    @SuppressWarnings("unchecked")
    void everyReadMapsItsRows() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(period.id());
        when(rs.getString("look")).thenReturn("christmas");
        when(rs.getTimestamp("starts_at")).thenReturn(Timestamp.from(start));
        when(rs.getTimestamp("ends_at")).thenReturn(Timestamp.from(end));
        when(rs.getInt("version")).thenReturn(3);
        when(rs.getObject("updated_by", UUID.class)).thenReturn(period.updatedBy());
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(start));
        // One stub per arity of the varargs query.
        when(jdbc.query(anyString(), any(RowMapper.class), any())).thenAnswer(inv -> rows(inv, rs));
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any())).thenAnswer(inv -> rows(inv, rs));
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any(), any())).thenAnswer(inv -> rows(inv, rs));

        assertThat(store.find(period.id())).contains(period);
        assertThat(store.findLive(start)).contains(period);
        assertThat(store.open(start)).containsExactly(period);
        assertThat(store.ended(start, 10)).containsExactly(period);
        assertThat(store.findOverlapping(start, end, null)).contains(period);
    }

    @Test
    void writesPassTheRowThrough() {
        store.insert(period);
        store.update(period);
        store.delete(period.id());

        verify(jdbc).update(anyString(), org.mockito.ArgumentMatchers.eq(period.id()),
                org.mockito.ArgumentMatchers.eq("christmas"), any(), any(), any(), any(), any(), any(), any());
        verify(jdbc).update(anyString(), org.mockito.ArgumentMatchers.eq(Timestamp.from(end)),
                org.mockito.ArgumentMatchers.eq(3), org.mockito.ArgumentMatchers.eq(period.updatedBy()), any(),
                org.mockito.ArgumentMatchers.eq(period.id()));
        verify(jdbc).update(anyString(), org.mockito.ArgumentMatchers.eq(period.id()));
    }

    @SuppressWarnings("unchecked")
    private static List<Period> rows(InvocationOnMock invocation, ResultSet rs) throws SQLException {
        return List.of(((RowMapper<Period>) invocation.getArgument(1)).mapRow(rs, 0));
    }
}
