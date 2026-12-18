package com.flowcortex.user.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.web.NotFoundException;
import org.springframework.security.access.AccessDeniedException;
import com.flowcortex.user.domain.Role;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class CallerFactsLoaderTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final RolePermissions rolePermissions = mock(RolePermissions.class);
    private final CallerFactsLoader loader = new CallerFactsLoader(jdbc, rolePermissions);
    private final UUID userId = UUID.randomUUID();

    @SuppressWarnings("unchecked")
    private void stubRow(String role, String status, Object adminDisabledAt, boolean staff, boolean superAdmin) {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(userId))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("role")).thenReturn(role);
            when(rs.getString("status")).thenReturn(status);
            when(rs.getObject("admin_disabled_at")).thenReturn(adminDisabledAt);
            when(rs.getBoolean("staff")).thenReturn(staff);
            when(rs.getBoolean("super_admin")).thenReturn(superAdmin);
            return List.of(mapper.mapRow(rs, 0));
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void throwsNotFoundWhenUserMissing() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(userId))).thenReturn(List.of());

        assertThatThrownBy(() -> loader.load(userId, true))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void throwsForbiddenWhenSuspended() {
        stubRow("USER", "SUSPENDED", null, false, false);

        assertThatThrownBy(() -> loader.load(userId, true))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void loadsActiveStaffWithRolePermissions() {
        stubRow("SUPPORT", "ACTIVE", null, true, false);
        when(rolePermissions.keysOf(Role.of("SUPPORT"))).thenReturn(Set.of(Permission.SUPPORT_TICKET_VIEW));

        CallerFacts facts = loader.load(userId, true);

        assertThat(facts.superAdmin()).isFalse();
        assertThat(facts.adminDisabled()).isFalse();
        assertThat(facts.consoleAccount()).isTrue();
        assertThat(facts.sessionMfa()).isTrue();
        assertThat(facts.keys()).containsExactly(Permission.SUPPORT_TICKET_VIEW);
    }

    @Test
    void skipsRolePermissionsWhenStaffIsAdminDisabled() {
        stubRow("SUPPORT", "ACTIVE", Instant.now(), true, false);

        CallerFacts facts = loader.load(userId, false);

        assertThat(facts.adminDisabled()).isTrue();
        assertThat(facts.consoleAccount()).isTrue();
        assertThat(facts.keys()).isEmpty();
        verifyNoInteractions(rolePermissions);
    }

    @Test
    void loadsActiveSuperAdminWithoutQueryingRolePermissions() {
        stubRow("SUPER_ADMIN", "ACTIVE", null, false, true);

        CallerFacts facts = loader.load(userId, true);

        assertThat(facts.superAdmin()).isTrue();
        assertThat(facts.adminDisabled()).isFalse();
        assertThat(facts.consoleAccount()).isTrue();
        assertThat(facts.keys()).isEmpty();
        verifyNoInteractions(rolePermissions);
    }

    @Test
    void ignoresAdminDisabledTimestampForEndUser() {
        stubRow("USER", "ACTIVE", Instant.now(), false, false);

        CallerFacts facts = loader.load(userId, false);

        assertThat(facts.superAdmin()).isFalse();
        assertThat(facts.adminDisabled()).isFalse();
        assertThat(facts.consoleAccount()).isFalse();
        assertThat(facts.keys()).isEmpty();
    }
}
