package com.flowcortex.mail.links;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class UnsubscribeLinkRepositoryTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final UnsubscribeLinkRepository repository = new UnsubscribeLinkRepository(jdbc);
    private final UUID memberId = UUID.randomUUID();
    private final UUID linkId = UUID.randomUUID();

    @Test
    void ensureLinkIdReturnsCreatedIdWithoutFallbackSelect() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(linkId);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), anyRowMapper())).thenAnswer(inv -> {
            RowMapper<UUID> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });

        UUID result = repository.ensureLinkId(memberId);

        assertThat(result).isEqualTo(linkId);
        verify(jdbc, never()).queryForObject(anyString(), any(SqlParameterSource.class), eq(UUID.class));
    }

    @Test
    void ensureLinkIdSelectsExistingIdOnConflict() {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), anyRowMapper())).thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(UUID.class))).thenReturn(linkId);

        UUID result = repository.ensureLinkId(memberId);

        assertThat(result).isEqualTo(linkId);
        verify(jdbc).queryForObject(anyString(), any(SqlParameterSource.class), eq(UUID.class));
    }

    @Test
    void stateReturnsRowOrNoneWhenMissing() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getBoolean("care")).thenReturn(true);
        when(rs.getBoolean("marketing")).thenReturn(false);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), anyRowMapper())).thenAnswer(inv -> {
            RowMapper<LinkState> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });

        assertThat(repository.state(memberId)).isEqualTo(new LinkState(true, false));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), anyRowMapper())).thenReturn(List.of());
        assertThat(repository.state(memberId)).isEqualTo(LinkState.NONE);
    }

    @Test
    void findReturnsMappedRowOrEmpty() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(linkId);
        when(rs.getObject("user_id", UUID.class)).thenReturn(memberId);
        when(rs.getBoolean("care")).thenReturn(false);
        when(rs.getBoolean("marketing")).thenReturn(true);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), anyRowMapper())).thenAnswer(inv -> {
            RowMapper<UnsubscribeLinkRepository.LinkRow> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });

        Optional<UnsubscribeLinkRepository.LinkRow> found = repository.find(linkId);

        assertThat(found).contains(new UnsubscribeLinkRepository.LinkRow(linkId, memberId, new LinkState(false, true)));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), anyRowMapper())).thenReturn(List.of());
        assertThat(repository.find(linkId)).isEmpty();
    }

    @Test
    void applyAndClearReturnWhetherHistoryRowWasInserted() throws SQLException {
        UUID historyId = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(historyId);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), anyRowMapper())).thenAnswer(inv -> {
            RowMapper<UUID> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });

        assertThat(repository.apply(linkId, memberId, LinkList.CARE, LinkSource.FOOTER_LINK, "reset-password")).isTrue();

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(anyString(), params.capture(), anyRowMapper());
        assertThat(params.getValue().getValue("action")).isEqualTo("unsubscribe");
        assertThat(params.getValue().getValue("list")).isEqualTo("care");
        assertThat(params.getValue().getValue("source")).isEqualTo("footer_link");
        assertThat(params.getValue().getValue("mailKey")).isEqualTo("reset-password");

        when(jdbc.query(anyString(), any(SqlParameterSource.class), anyRowMapper())).thenReturn(List.of());
        assertThat(repository.clear(linkId, memberId, LinkList.MARKETING, LinkSource.PREFERENCES)).isFalse();
    }

    @SuppressWarnings("unchecked")
    private static <T> RowMapper<T> anyRowMapper() {
        return any(RowMapper.class);
    }
}
