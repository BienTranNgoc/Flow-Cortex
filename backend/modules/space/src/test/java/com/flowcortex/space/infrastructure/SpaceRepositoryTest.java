package com.flowcortex.space.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.space.api.SpaceContext;
import com.flowcortex.space.api.SpaceRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class SpaceRepositoryTest {

    private NamedParameterJdbcTemplate jdbc;
    private SpaceRepository repository;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        repository = new SpaceRepository(jdbc, clock);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findPersonalMapsRowWhenPresent() throws SQLException {
        UUID ownerId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(spaceId);
        when(rs.getString("role")).thenReturn("manager");
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<SpaceContext>) inv.getArgument(2)).mapRow(rs, 0)));

        assertThat(repository.findPersonal(ownerId))
                .contains(new SpaceContext(spaceId, SpaceRole.MANAGER));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findPersonalReturnsEmptyWhenMissing() {
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        assertThat(repository.findPersonal(UUID.randomUUID())).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void ensurePersonalReturnsExistingWithoutInserting() {
        UUID ownerId = UUID.randomUUID();
        SpaceContext existing = new SpaceContext(UUID.randomUUID(), SpaceRole.MANAGER);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(existing));

        assertThat(repository.ensurePersonal(ownerId)).isEqualTo(existing);
        verify(jdbc, never()).update(anyString(), any(MapSqlParameterSource.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void ensurePersonalInsertsWhenMissingAndReturnsCreatedContext() {
        UUID ownerId = UUID.randomUUID();
        SpaceContext created = new SpaceContext(UUID.randomUUID(), SpaceRole.MANAGER);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(created));

        assertThat(repository.ensurePersonal(ownerId)).isEqualTo(created);
        verify(jdbc, times(2)).update(anyString(), any(MapSqlParameterSource.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void ensurePersonalThrowsWhenMissingAfterInsert() {
        UUID ownerId = UUID.randomUUID();
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        assertThatThrownBy(() -> repository.ensurePersonal(ownerId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(ownerId.toString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void findMemberRoleMapsRoleWhenPresent() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("role")).thenReturn("editor");
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<SpaceRole>) inv.getArgument(2)).mapRow(rs, 0)));

        assertThat(repository.findMemberRole(UUID.randomUUID(), UUID.randomUUID()))
                .contains(SpaceRole.EDITOR);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findMemberRoleReturnsEmptyWhenNotMember() {
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        assertThat(repository.findMemberRole(UUID.randomUUID(), UUID.randomUUID())).isEmpty();
    }
}
