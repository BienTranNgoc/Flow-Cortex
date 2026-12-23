package com.flowcortex.trash.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.trash.api.PurgeOutcome;
import com.flowcortex.trash.api.RestoreOutcome;
import com.flowcortex.trash.api.TrashItemRef;
import com.flowcortex.trash.api.TrashProvider;
import com.flowcortex.trash.application.TrashListing.Entry;
import com.flowcortex.trash.application.TrashListing.Query;
import com.flowcortex.trash.application.TrashListing.Result;
import com.flowcortex.trash.application.TrashListing.Sort;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class TrashListingTest {

    private static final Instant NOW = Instant.parse("2026-10-10T12:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();
    private static final TrashProperties PROPS = new TrashProperties(true, Duration.ofDays(30), Duration.ofDays(3),
            Duration.ofHours(1), Duration.ofHours(1));

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void returnsEmptyWhenNoProvidersExist() {
        TrashListing listing = new TrashListing(jdbc, new TrashProviders(List.of()), PROPS, clock);

        Result result = listing.list(OWNER, new Query(null, "", Sort.RECENT, 0, 20));

        assertThat(result.items()).isEmpty();
        assertThat(result.total()).isZero();
        assertThat(result.counts()).containsExactly(Map.entry(TrashListing.ALL, 0L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsEmptyWithCountsWhenFilteringByUnprovidedType() throws Exception {
        TrashListing listing = new TrashListing(jdbc, new TrashProviders(List.of(provider("doc", 10))), PROPS, clock);
        ResultSet countRs = mock(ResultSet.class);
        when(countRs.getString("item_type")).thenReturn("doc");
        when(countRs.getLong("n")).thenReturn(3L);
        when(jdbc.query(contains("GROUP BY"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<Map.Entry<String, Long>>) inv.getArgument(2)).mapRow(countRs, 0)));

        Result result = listing.list(OWNER, new Query("retired", "", Sort.RECENT, 0, 20));

        assertThat(result.items()).isEmpty();
        assertThat(result.total()).isZero();
        assertThat(result.counts()).containsExactly(Map.entry("doc", 3L), Map.entry(TrashListing.ALL, 3L));
    }

    @Test
    void returnsEmptyWhenTotalIsZeroOrNull() {
        TrashListing listing = new TrashListing(jdbc, new TrashProviders(List.of(provider("doc", 10))), PROPS, clock);
        when(jdbc.query(contains("GROUP BY"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(0L, (Long) null);

        assertThat(listing.list(OWNER, new Query(null, "", Sort.RECENT, 0, 20)).items()).isEmpty();
        assertThat(listing.list(OWNER, new Query("doc", "abc", Sort.EXPIRING, 0, 20)).items()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void listsItemsWithSearchSortAndCounts() throws Exception {
        TrashListing listing = new TrashListing(jdbc,
                new TrashProviders(List.of(provider("doc", 10), provider("note", 20))), PROPS, clock);

        ResultSet countRs = mock(ResultSet.class);
        when(countRs.getString("item_type")).thenReturn("doc");
        when(countRs.getLong("n")).thenReturn(2L);
        when(jdbc.query(contains("GROUP BY"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<Map.Entry<String, Long>>) inv.getArgument(2)).mapRow(countRs, 0)));

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(1L);

        Instant deletedAt = NOW.minus(Duration.ofDays(5));
        ResultSet itemRs = mock(ResultSet.class);
        when(itemRs.getTimestamp("deleted_at")).thenReturn(Timestamp.from(deletedAt));
        when(itemRs.getString("item_type")).thenReturn("doc");
        when(itemRs.getString("item_id")).thenReturn("item-1");
        when(itemRs.getString("name")).thenReturn("Report");
        when(itemRs.getString("location_code")).thenReturn("loc.root");
        when(itemRs.getBoolean("deleted_by_owner")).thenReturn(true);
        when(jdbc.query(contains("ORDER BY"), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<Entry>) inv.getArgument(2)).mapRow(itemRs, 0)));

        Result result = listing.list(OWNER, new Query("doc", "rep", Sort.EXPIRING, 1, 10));

        assertThat(result.total()).isEqualTo(1L);
        assertThat(result.counts()).containsExactly(
                Map.entry("doc", 2L), Map.entry("note", 0L), Map.entry(TrashListing.ALL, 2L));
        assertThat(result.items()).singleElement().satisfies(entry -> {
            assertThat(entry.type()).isEqualTo("doc");
            assertThat(entry.itemId()).isEqualTo("item-1");
            assertThat(entry.name()).isEqualTo("Report");
            assertThat(entry.locationCode()).isEqualTo("loc.root");
            assertThat(entry.deletedAt()).isEqualTo(deletedAt);
            assertThat(entry.deletedByOwner()).isTrue();
            assertThat(entry.remainingDays()).isEqualTo(25);
        });
        verify(jdbc).query(contains("deleted_by"), any(SqlParameterSource.class), any(RowMapper.class));
    }

    private static TrashProvider provider(String type, int rank) {
        return new TrashProvider() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public int purgeRank() {
                return rank;
            }

            @Override
            public boolean remindsBeforeExpiry() {
                return false;
            }

            @Override
            public RestoreOutcome restore(TrashItemRef item) {
                return new RestoreOutcome.Restored();
            }

            @Override
            public PurgeOutcome purge(TrashItemRef item) {
                return new PurgeOutcome.Purged();
            }
        };
    }
}
