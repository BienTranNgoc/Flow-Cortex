package com.flowcortex.billing.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.catalog.CatalogueReader.CycleRow;
import com.flowcortex.billing.catalog.CatalogueReader.PlanRow;
import com.flowcortex.billing.catalog.CatalogueReader.SaleRow;
import com.flowcortex.billing.catalog.CatalogueReader.TopupRow;
import com.flowcortex.billing.catalog.TierOrder.OrderableTier;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class CatalogueReaderTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private static final Instant NOW = Instant.parse("2026-12-22T00:00:00Z");

    private final CatalogueReader reader = new CatalogueReader(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));

    @SuppressWarnings("unchecked")
    @Test
    void readPlansMapsTiersAndCycles() throws Exception {
        ResultSet tierRs = mock(ResultSet.class);
        when(tierRs.getString("id")).thenReturn("pro");
        when(tierRs.getString("name")).thenReturn("Pro");
        when(tierRs.getString("name_en")).thenReturn("Pro EN");
        when(tierRs.getString("tagline_vi")).thenReturn("Tag VI");
        when(tierRs.getString("tagline_en")).thenReturn("Tag EN");
        when(tierRs.getString("marketing")).thenReturn("{\"vi\":[\"A\"],\"en\":[\"B\"]}");
        when(tierRs.getBoolean("popular")).thenReturn(true);

        when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(tierRs, 0));
        });

        ResultSet cycleRs = mock(ResultSet.class);
        when(cycleRs.getString("tier_id")).thenReturn("pro");
        when(cycleRs.getString("billing_cycle")).thenReturn("monthly");
        when(cycleRs.getLong("price_vnd")).thenReturn(199_000L);
        when(cycleRs.getLong("included_credits_per_month")).thenReturn(500L);

        ResultSet onSaleRs = mock(ResultSet.class);
        when(onSaleRs.getString("tier_id")).thenReturn("pro");
        when(onSaleRs.getString("billing_cycle")).thenReturn("yearly");
        when(onSaleRs.getLong("price_vnd")).thenReturn(1_990_000L);
        when(onSaleRs.getLong("sale_price_vnd")).thenReturn(990_000L);
        when(onSaleRs.getString("slug")).thenReturn("sale");
        when(onSaleRs.getString("name")).thenReturn("Sale VI");
        when(onSaleRs.getString("name_en")).thenReturn("Sale EN");
        Instant starts = Instant.parse("2026-12-04T17:00:00Z");
        Instant ends = Instant.parse("2027-01-05T16:59:00Z");
        when(onSaleRs.getTimestamp("starts_at")).thenReturn(Timestamp.from(starts));
        when(onSaleRs.getTimestamp("ends_at")).thenReturn(Timestamp.from(ends));

        doAnswer(inv -> {
            assertThat(inv.<Map<String, Object>>getArgument(1)).containsExactly(entry("now", Timestamp.from(NOW)));
            RowCallbackHandler handler = inv.getArgument(2);
            handler.processRow(cycleRs);
            handler.processRow(onSaleRs);
            return null;
        }).when(jdbc).query(anyString(), anyMap(), any(RowCallbackHandler.class));

        List<PlanRow> plans = reader.readPlans();
        assertThat(plans).hasSize(1);
        assertThat(plans.getFirst().id()).isEqualTo("pro");
        assertThat(plans.getFirst().cycles()).containsExactly(
                new CycleRow("monthly", 199_000L, 500L, null),
                new CycleRow("yearly", 1_990_000L, 0L,
                        new SaleRow(990_000L, "sale", "Sale VI", "Sale EN", starts, ends)));
    }

    @SuppressWarnings("unchecked")
    @Test
    void readTopupPackagesAndOrderableTiersMapRows() throws Exception {
        UUID pkgId = UUID.randomUUID();
        ResultSet topupRs = mock(ResultSet.class);
        when(topupRs.getObject("id", UUID.class)).thenReturn(pkgId);
        when(topupRs.getString("name")).thenReturn("Starter");
        when(topupRs.getString("name_en")).thenReturn("Starter EN");
        when(topupRs.getString("description")).thenReturn("Desc");
        when(topupRs.getString("description_en")).thenReturn("Desc EN");
        when(topupRs.getString("eyebrow")).thenReturn("Best");
        when(topupRs.getString("eyebrow_en")).thenReturn("Best EN");
        when(topupRs.getLong("price_vnd")).thenReturn(50_000L);
        when(topupRs.getLong("credits")).thenReturn(100L);
        when(topupRs.getString("group_key")).thenReturn("small");
        when(topupRs.getInt("sort_order")).thenReturn(1);

        when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(topupRs, 0));
        });

        List<TopupRow> topups = reader.readTopupPackages();
        assertThat(topups).hasSize(1);
        assertThat(topups.getFirst().id()).isEqualTo(pkgId);

        ResultSet pricedRs = mock(ResultSet.class);
        when(pricedRs.getString("id")).thenReturn("pro");
        when(pricedRs.getInt("sort_order")).thenReturn(2);
        when(pricedRs.getObject("price_vnd", Long.class)).thenReturn(199_000L);

        ResultSet freeRs = mock(ResultSet.class);
        when(freeRs.getString("id")).thenReturn("free");
        when(freeRs.getInt("sort_order")).thenReturn(1);
        when(freeRs.getObject("price_vnd", Long.class)).thenReturn(null);

        when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(freeRs, 0), mapper.mapRow(pricedRs, 1));
        });

        List<OrderableTier> orderable = reader.readOrderableTiers();
        assertThat(orderable).hasSize(2);
        assertThat(orderable.get(0).monthlyPriceVnd()).isEmpty();
        assertThat(orderable.get(1).monthlyPriceVnd()).hasValue(199_000L);
    }
}
