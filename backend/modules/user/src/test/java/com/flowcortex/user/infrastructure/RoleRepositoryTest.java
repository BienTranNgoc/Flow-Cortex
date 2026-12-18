package com.flowcortex.user.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;

class RoleRepositoryTest {

    private JdbcTemplate jdbc;
    private RoleRepository repo;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        repo = new RoleRepository(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findByCodeAndFindAllMapRoleRows() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("code")).thenReturn("ADMIN");
        when(rs.getString("name")).thenReturn("Admin");
        when(rs.getBoolean("system")).thenReturn(true);
        when(rs.getBoolean("staff")).thenReturn(false);
        when(rs.getBoolean("super_admin")).thenReturn(true);

        when(jdbc.query(anyString(), any(RowMapper.class), eq("ADMIN"))).thenAnswer(inv -> {
            RowMapper<RoleRow> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(repo.findByCode("ADMIN")).contains(new RoleRow("ADMIN", "Admin", true, false, true));

        when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<RoleRow> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(repo.findAll()).containsExactly(new RoleRow("ADMIN", "Admin", true, false, true));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findDetailAndFindAllDetailsMapDetailRows() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("code")).thenReturn("SUPPORT");
        when(rs.getString("name")).thenReturn("Support");
        when(rs.getString("description")).thenReturn("Help desk");
        when(rs.getBoolean("system")).thenReturn(false);
        when(rs.getBoolean("staff")).thenReturn(true);
        when(rs.getBoolean("super_admin")).thenReturn(false);
        when(rs.getInt("permissions_version")).thenReturn(2);

        when(jdbc.query(anyString(), any(RowMapper.class), eq("SUPPORT"))).thenAnswer(inv -> {
            RowMapper<RoleDetailRow> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(repo.findDetail("SUPPORT"))
                .contains(new RoleDetailRow("SUPPORT", "Support", "Help desk", false, true, false, 2));

        when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<RoleDetailRow> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(repo.findAllDetails())
                .containsExactly(new RoleDetailRow("SUPPORT", "Support", "Help desk", false, true, false, 2));
    }

    @Test
    void namesByCodeHolderCountsAndKeysByRoleCollectRows() throws SQLException {
        doAnswer(inv -> {
            RowCallbackHandler rch = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("code")).thenReturn("ADMIN");
            when(rs.getString("name")).thenReturn("Admin");
            rch.processRow(rs);
            return null;
        }).when(jdbc).query(eq("SELECT code, name FROM role"), any(RowCallbackHandler.class));
        assertThat(repo.namesByCode()).isEqualTo(Map.of("ADMIN", "Admin"));

        doAnswer(inv -> {
            RowCallbackHandler rch = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("role")).thenReturn("MEMBER");
            when(rs.getInt("holders")).thenReturn(5);
            rch.processRow(rs);
            return null;
        }).when(jdbc).query(eq("SELECT role, count(*) AS holders FROM app_user GROUP BY role"),
                any(RowCallbackHandler.class));
        assertThat(repo.holderCounts()).isEqualTo(Map.of("MEMBER", 5));

        doAnswer(inv -> {
            RowCallbackHandler rch = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("role_code")).thenReturn("SUPPORT", "SUPPORT");
            when(rs.getString("permission_key")).thenReturn("user.account.view", "user.account.update");
            rch.processRow(rs);
            rch.processRow(rs);
            return null;
        }).when(jdbc).query(eq("SELECT role_code, permission_key FROM role_permission ORDER BY role_code, permission_key"),
                any(RowCallbackHandler.class));
        assertThat(repo.keysByRole())
                .isEqualTo(Map.of("SUPPORT", List.of("user.account.view", "user.account.update")));
    }

    @Test
    void existsAndHolderCountHandleNullAndValues() {
        when(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM role WHERE code = ?)", Boolean.class, "ADMIN"))
                .thenReturn(Boolean.TRUE);
        when(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM role WHERE code = ?)", Boolean.class, "NOPE"))
                .thenReturn(null);
        assertThat(repo.exists("ADMIN")).isTrue();
        assertThat(repo.exists("NOPE")).isFalse();

        when(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE role = ?", Integer.class, "ADMIN"))
                .thenReturn(3);
        when(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE role = ?", Integer.class, "EMPTY"))
                .thenReturn(null);
        assertThat(repo.holderCount("ADMIN")).isEqualTo(3);
        assertThat(repo.holderCount("EMPTY")).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void insertUpdateDeleteBumpVersionAndReplaceKeys() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("code")).thenReturn("CUSTOM_1");
        when(jdbc.query(anyString(), any(RowMapper.class), eq("CUSTOM_1"), eq("Custom"), eq("Desc")))
                .thenAnswer(inv -> {
                    RowMapper<String> mapper = inv.getArgument(1);
                    return List.of(mapper.mapRow(rs, 0));
                });
        assertThat(repo.insertCustomIfAbsent("CUSTOM_1", "Custom", "Desc")).contains("CUSTOM_1");

        repo.updateText("CUSTOM_1", "New", "New desc");
        verify(jdbc).update("UPDATE role SET name = ?, description = ?, updated_at = now() WHERE code = ?",
                "New", "New desc", "CUSTOM_1");

        when(jdbc.update("DELETE FROM role WHERE code = ?", "CUSTOM_1")).thenReturn(1);
        assertThat(repo.delete("CUSTOM_1")).isEqualTo(1);

        ResultSet vrs = mock(ResultSet.class);
        when(vrs.getInt(1)).thenReturn(4);
        when(jdbc.query(anyString(), any(RowMapper.class), eq("CUSTOM_1"), eq(3)))
                .thenAnswer(inv -> {
                    RowMapper<Integer> mapper = inv.getArgument(1);
                    return List.of(mapper.mapRow(vrs, 0));
                });
        assertThat(repo.bumpVersion("CUSTOM_1", 3)).contains(4);

        repo.replaceKeys("CUSTOM_1", List.of("z.key", "a.key"));
        verify(jdbc).update("DELETE FROM role_permission WHERE role_code = ?", "CUSTOM_1");
        ArgumentCaptor<List<Object[]>> batchCaptor = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(eq("INSERT INTO role_permission (role_code, permission_key) VALUES (?, ?)"),
                batchCaptor.capture());
        assertThat(batchCaptor.getValue()).hasSize(2);
        assertThat(batchCaptor.getValue().get(0)).containsExactly("CUSTOM_1", "a.key");
        assertThat(batchCaptor.getValue().get(1)).containsExactly("CUSTOM_1", "z.key");
    }
}
