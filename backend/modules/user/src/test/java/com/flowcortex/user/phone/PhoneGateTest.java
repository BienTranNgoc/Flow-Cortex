package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.user.phone.PhoneGateDecision.GateFacts;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class PhoneGateTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    void disabledGateNeverQueriesAndNeverHolds() {
        PhoneGate gate = new PhoneGate(false, jdbc);
        assertThat(gate.holds(UUID.randomUUID())).isFalse();
        verifyNoInteractions(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void enabledGateReadsFactsAndEvaluatesDecision() throws SQLException {
        PhoneGate gate = new PhoneGate(true, jdbc);
        UUID userId = UUID.randomUUID();

        ResultSet unverifiedUser = mock(ResultSet.class);
        when(unverifiedUser.getTimestamp("verified_at")).thenReturn(null);
        when(unverifiedUser.getBoolean("staff")).thenReturn(false);
        when(unverifiedUser.getBoolean("super_admin")).thenReturn(false);

        ResultSet verifiedUser = mock(ResultSet.class);
        when(verifiedUser.getTimestamp("verified_at")).thenReturn(Timestamp.from(Instant.now()));
        when(verifiedUser.getBoolean("staff")).thenReturn(false);
        when(verifiedUser.getBoolean("super_admin")).thenReturn(false);

        when(jdbc.query(anyString(), any(RowMapper.class), eq(userId)))
                .thenAnswer(inv -> List.of(((RowMapper<GateFacts>) inv.getArgument(1)).mapRow(unverifiedUser, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<GateFacts>) inv.getArgument(1)).mapRow(verifiedUser, 0)))
                .thenReturn(List.of());

        assertThat(gate.holds(userId)).isTrue();
        assertThat(gate.holds(userId)).isFalse();
        assertThat(gate.holds(userId)).isFalse();
    }
}
