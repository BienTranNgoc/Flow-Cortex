package com.flowcortex.workflow.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.application.MarketplaceQuery;
import com.flowcortex.workflow.application.MarketplaceQuery.Browse;
import com.flowcortex.workflow.application.MarketplaceQuery.Sort;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class MarketplaceQueriesTest {

    private NamedParameterJdbcTemplate jdbc;
    private MarketplaceQueries queries;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        queries = new MarketplaceQueries(jdbc, true, 0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageBuildsQueryForAllSortsTermsStepTypesAndNullTotal() throws Exception {
        UUID wfId = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(5L, null, 1L, 1L, 1L);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<MarketplaceQueries.CatalogueRow> mapper = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("workflow_id", UUID.class)).thenReturn(wfId);
            when(rs.getInt("members_30d")).thenReturn(12);
            when(rs.getInt("rating_count")).thenReturn(4);
            when(rs.getInt("rating_sum")).thenReturn(18);
            return List.of(mapper.mapRow(rs, 0));
        });

        MarketplaceQueries.CataloguePage first = queries.page(
                new Browse(List.of("video", "ad"), Set.of("GENERATE_TEXT"), Sort.TRENDING, 1, 10));
        assertThat(first.total()).isEqualTo(5L);
        assertThat(first.rows()).containsExactly(new MarketplaceQueries.CatalogueRow(wfId, 12, 4, 18));

        MarketplaceQueries.CataloguePage second = queries.page(
                new Browse(List.of(), Set.of(), Sort.POPULAR, 0, 20));
        assertThat(second.total()).isZero();

        queries.page(new Browse(List.of(), Set.of(), Sort.NEWEST, 0, 10));
        queries.page(new Browse(List.of(), Set.of(), Sort.TOP_RATED, 0, 10));
        queries.page(new Browse(List.of(), Set.of(), Sort.NAME, 0, 10));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(5))
                .query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        assertThat(sqlCaptor.getAllValues().get(0)).contains("trending_score");
        assertThat(sqlCaptor.getAllValues().get(1)).contains("members_30d");
        assertThat(sqlCaptor.getAllValues().get(2)).contains("pv.published_at");
        assertThat(sqlCaptor.getAllValues().get(3)).contains("rating_sum");
        assertThat(sqlCaptor.getAllValues().get(4)).contains("workflow_search_fold(w.name) ASC");
    }

    @Test
    @SuppressWarnings("unchecked")
    void recommendedUsesAffinityWhenSharingExistsAndFallsBackOtherwise() {
        UUID caller = UUID.randomUUID();
        UUID excludedId = UUID.randomUUID();
        Instant now = Instant.parse("2026-06-01T00:00:00Z");
        MarketplaceQueries.CatalogueRow row = new MarketplaceQueries.CatalogueRow(UUID.randomUUID(), 2, 1, 5);

        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class), eq(String.class)))
                .thenReturn(List.of("GENERATE_TEXT"), List.of("GENERATE_TEXT"), List.of());
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(row), List.of(), List.of(row), List.of(row));

        assertThat(queries.recommended(caller, 5, now, Set.of(excludedId))).containsExactly(row);
        assertThat(queries.recommended(caller, 5, now, Set.of())).containsExactly(row);
        assertThat(queries.recommended(caller, 5, now, Set.of())).containsExactly(row);
    }

    @Test
    @SuppressWarnings("unchecked")
    void similarSupportsEmptyAndNonEmptyExclusions() {
        UUID caller = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        Instant now = Instant.parse("2026-06-01T00:00:00Z");
        MarketplaceQueries.CatalogueRow row = new MarketplaceQueries.CatalogueRow(UUID.randomUUID(), 3, 2, 9);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(row));

        assertThat(queries.similar(caller, wfId, 4, now, Set.of())).containsExactly(row);
        assertThat(queries.similar(caller, wfId, 4, now, Set.of(UUID.randomUUID()))).containsExactly(row);

        ArgumentCaptor<MapSqlParameterSource> captor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, org.mockito.Mockito.times(2)).query(anyString(), captor.capture(), any(RowMapper.class));
        assertThat(captor.getAllValues().get(0).getValue("minSupport")).isEqualTo(1);
        assertThat(captor.getAllValues().get(1).hasValue("excluded")).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void facetsStatsCountMineAndBookmarkedAmongMapResults() throws Exception {
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<MarketplaceQueries.Facet> mapper = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("type")).thenReturn("GENERATE_IMAGE");
            when(rs.getLong("workflows")).thenReturn(7L);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(queries.facets()).containsExactly(new MarketplaceQueries.Facet("GENERATE_IMAGE", 7L));

        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<MarketplaceQueries.Stats> mapper = inv.getArgument(2);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getLong("workflows")).thenReturn(15L);
                    when(rs.getLong("builders")).thenReturn(6L);
                    return mapper.mapRow(rs, 0);
                });
        assertThat(queries.stats()).isEqualTo(new MarketplaceQueries.Stats(15L, 6L));

        UUID caller = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(3L, null);
        assertThat(queries.countMine(caller)).isEqualTo(3L);
        assertThat(queries.countMine(caller)).isZero();

        UUID saved = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(saved));
        assertThat(queries.bookmarkedAmong(caller, List.of(saved))).containsExactly(saved);

        NamedParameterJdbcTemplate untouched = mock(NamedParameterJdbcTemplate.class);
        MarketplaceQueries emptyCheck = new MarketplaceQueries(untouched, false, 3);
        assertThat(emptyCheck.bookmarkedAmong(caller, List.of())).isEmpty();
        assertThat(emptyCheck.publishedNames(List.of())).isEmpty();
        verifyNoInteractions(untouched);
        assertThat(MarketplaceQuery.DEFAULT_SIZE).isEqualTo(20);
    }
}
