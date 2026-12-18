package com.flowcortex.user.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.user.api.UserQuery;
import com.flowcortex.user.api.UserQuery.Sort;
import com.flowcortex.user.api.UserStats;
import com.flowcortex.user.api.UserView;
import com.flowcortex.user.domain.AccountState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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

class UserDirectoryRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-10-14T12:00:00Z");
    private static final UUID SCOPE = UUID.randomUUID();

    private NamedParameterJdbcTemplate jdbc;
    private UserDirectoryRepository repo;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        repo = new UserDirectoryRepository(jdbc);
    }

    @Test
    void countBuildsWhereWithRoleStateAndEscapedSearch() {
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource> paramCaptor = ArgumentCaptor.forClass(SqlParameterSource.class);
        when(jdbc.queryForObject(sqlCaptor.capture(), paramCaptor.capture(), eq(Long.class))).thenReturn(7L);

        UserQuery query = new UserQuery("a_b%c\\", Optional.of("MEMBER"), Optional.of(AccountState.LOCKED),
                Sort.NEWEST);
        assertThat(repo.count(SCOPE, query, NOW)).isEqualTo(7L);
        assertThat(sqlCaptor.getValue())
                .contains("u.owner_id = :scope")
                .contains("u.role = :role")
                .contains("u.locked_until > :now")
                .contains("LIKE :pattern");
        assertThat(paramCaptor.getValue().getValue("pattern")).isEqualTo("%a\\_b\\%c\\\\%");
    }

    @Test
    void countReturnsZeroWhenJdbcReturnsNullAndCoversAllStates() {
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(null);
        for (AccountState state : AccountState.values()) {
            UserQuery query = new UserQuery("   ", Optional.empty(), Optional.of(state), Sort.NEWEST);
            assertThat(repo.count(SCOPE, query, NOW)).isZero();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageCoversAllSortsAndMapsUserView() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        UUID id = UUID.randomUUID();
        OffsetDateTime confirmed = NOW.minusSeconds(3600).atOffset(ZoneOffset.UTC);
        OffsetDateTime futureLock = NOW.plusSeconds(600).atOffset(ZoneOffset.UTC);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getObject("owner_id", UUID.class)).thenReturn(SCOPE);
        when(rs.getString("email")).thenReturn("alice@example.com");
        when(rs.getString("name")).thenReturn("Alice");
        when(rs.getString("role")).thenReturn("MEMBER");
        when(rs.getString("role_name")).thenReturn("Member");
        when(rs.getString("status")).thenReturn("ACTIVE");
        when(rs.getObject("created_at", OffsetDateTime.class)).thenReturn(confirmed);
        when(rs.getObject("updated_at", OffsetDateTime.class)).thenReturn(confirmed);
        when(rs.getString("username")).thenReturn("alice");
        when(rs.getObject("email_confirmed_at", OffsetDateTime.class)).thenReturn(confirmed);
        when(rs.getObject("locked_until", OffsetDateTime.class)).thenReturn(futureLock, null);
        when(rs.getBoolean("has_password")).thenReturn(true);
        when(rs.getBoolean("google_linked")).thenReturn(false);
        when(rs.getBoolean("admin_disabled")).thenReturn(false);
        when(rs.getBoolean("staff_target")).thenReturn(false);
        when(rs.getBoolean("totp_enabled")).thenReturn(true);

        for (Sort sort : Sort.values()) {
            ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
            when(jdbc.query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                    .thenAnswer(inv -> {
                        RowMapper<UserView> mapper = inv.getArgument(2);
                        return List.of(mapper.mapRow(rs, 0));
                    });
            UserQuery query = new UserQuery(null, Optional.empty(), Optional.empty(), sort);
            List<UserView> views = repo.page(SCOPE, query, NOW, 0, 20);
            assertThat(views).hasSize(1);
            assertThat(sqlCaptor.getValue()).contains("ORDER BY ");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void statsMapsCounts() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("total")).thenReturn(10L);
        when(rs.getLong("active")).thenReturn(6L);
        when(rs.getLong("pending")).thenReturn(2L);
        when(rs.getLong("locked")).thenReturn(1L);
        when(rs.getLong("suspended")).thenReturn(1L);
        when(rs.getLong("recent")).thenReturn(3L);

        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<UserStats> mapper = inv.getArgument(2);
                    return mapper.mapRow(rs, 0);
                });

        UserStats stats = repo.stats(SCOPE, NOW);
        assertThat(stats).isEqualTo(new UserStats(10, 6, 2, 1, 1, 3));
    }

    @Test
    void roleExistsAndStaffTargetHandleTrueAndNull() {
        when(jdbc.queryForObject(eq("SELECT EXISTS (SELECT 1 FROM role WHERE code = :code)"),
                any(MapSqlParameterSource.class), eq(Boolean.class))).thenReturn(Boolean.TRUE, (Boolean) null);
        assertThat(repo.roleExists("ADMIN")).isTrue();
        assertThat(repo.roleExists("NONE")).isFalse();

        when(jdbc.queryForObject(
                eq("SELECT EXISTS (SELECT 1 FROM role WHERE code = :code AND (staff OR super_admin))"),
                any(MapSqlParameterSource.class), eq(Boolean.class))).thenReturn(Boolean.TRUE, Boolean.FALSE);
        assertThat(repo.staffTarget("SUPPORT")).isTrue();
        assertThat(repo.staffTarget("MEMBER")).isFalse();
    }
}
