package com.flowcortex.billing.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class BillingProfileRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID USER = UUID.randomUUID();
    private static final UUID ID = UUID.randomUUID();

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final BillingProfileRepository repo = new BillingProfileRepository(jdbc);

    @SuppressWarnings("unchecked")
    @Test
    void allRepositoryMethodsExecuteAndMapRows() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(ID);
        when(rs.getString("type")).thenReturn("business");
        when(rs.getString("legal_name")).thenReturn("Cong ty ABC");
        when(rs.getString("tax_code")).thenReturn("0123456789");
        when(rs.getString("personal_id_number")).thenReturn(null);
        when(rs.getString("address")).thenReturn("123 Le Loi");
        when(rs.getString("email")).thenReturn("inv@abc.vn");
        when(rs.getBoolean("is_default")).thenReturn(true);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class))).thenReturn(3);
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);

        repo.lock(USER);
        verify(jdbc).queryForObject(anyString(), any(SqlParameterSource.class), eq(Object.class));

        assertThat(repo.list(USER)).hasSize(1);
        assertThat(repo.find(USER, ID)).isPresent();
        assertThat(repo.findDefault(USER)).isPresent();
        assertThat(repo.count(USER)).isEqualTo(3);

        ProfileFields fields = new ProfileFields("business", "Cong ty ABC", "0123456789", null, "123 Le Loi",
                "inv@abc.vn");
        repo.insert(USER, ID, fields, NOW);
        assertThat(repo.update(USER, ID, fields, NOW)).isEqualTo(1);
        repo.clearDefault(USER, NOW);
        assertThat(repo.markDefault(USER, ID, NOW)).isEqualTo(1);
        assertThat(repo.delete(USER, ID)).isEqualTo(1);
        assertThat(repo.oldestId(USER)).contains(ID);
    }
}
