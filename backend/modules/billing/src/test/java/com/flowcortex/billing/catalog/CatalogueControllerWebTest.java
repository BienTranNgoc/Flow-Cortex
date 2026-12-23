package com.flowcortex.billing.catalog;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.billing.catalog.CatalogueReader.CycleRow;
import com.flowcortex.billing.catalog.CatalogueReader.PlanRow;
import com.flowcortex.billing.catalog.CatalogueReader.SaleRow;
import com.flowcortex.billing.catalog.CatalogueReader.TopupRow;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CatalogueControllerWebTest {

    private final CatalogueReader reader = mock(CatalogueReader.class);
    private final CatalogueTelemetry telemetry = new CatalogueTelemetry(new SimpleMeterRegistry());
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new CatalogueController(reader, telemetry)).build();

    @Test
    void plansAndTopupPackagesRoutesReturnMappedResponses() throws Exception {
        PlanRow plan = new PlanRow("pro", "Pro", "Pro EN", "Tag VI", "Tag EN",
                new MarketingCopy(List.of("Tính năng"), List.of("Feature")), true,
                List.of(new CycleRow("monthly", 199_000L, 500L, null)));
        UUID topupId = UUID.randomUUID();
        TopupRow topup = new TopupRow(topupId, "Gói nhỏ", "Small", "Mô tả", "Desc", "Hot", "Hot",
                50_000L, 100L, "small", 1);

        when(reader.readPlans()).thenReturn(List.of(plan));
        when(reader.readTopupPackages()).thenReturn(List.of(topup));

        mvc.perform(get("/api/v1/billing/plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("pro"))
                .andExpect(jsonPath("$.data[0].isPopular").value(true))
                .andExpect(jsonPath("$.data[0].cycles[0].priceVnd").value(199_000))
                .andExpect(jsonPath("$.data[0].cycles[0].sale").value(nullValue()));

        mvc.perform(get("/api/v1/billing/topup-packages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(topupId.toString()))
                .andExpect(jsonPath("$.data[0].credits").value(100));
    }

    @Test
    void aRunningSaleCarriesItsCampaignAndThePercentRoundedHalfUp() throws Exception {
        // The three seeded plans, then an exact half and just under a half.
        long[][] prices = {{799_000, 449_000, 44}, {1_999_000, 1_099_000, 45}, {5_199_000, 2_699_000, 48},
                {1_000, 875, 13}, {1_000, 876, 12}};
        Instant starts = Instant.parse("2026-12-04T17:00:00Z");
        Instant ends = Instant.parse("2027-01-05T16:59:00Z");
        List<CycleRow> cycles = Arrays.stream(prices)
                .map(p -> new CycleRow("monthly", p[0], 0L,
                        new SaleRow(p[1], "hs2026", "Khuyến mãi", "Holiday Sale", starts, ends)))
                .toList();
        when(reader.readPlans()).thenReturn(List.of(new PlanRow("pro", "Pro", null, null, null,
                new MarketingCopy(List.of(), List.of()), false, cycles)));

        ResultActions result = mvc.perform(get("/api/v1/billing/plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].cycles[0].priceVnd").value(799_000))
                .andExpect(jsonPath("$.data[0].cycles[0].sale.priceVnd").value(449_000))
                .andExpect(jsonPath("$.data[0].cycles[0].sale.campaign.slug").value("hs2026"))
                .andExpect(jsonPath("$.data[0].cycles[0].sale.campaign.name").value("Khuyến mãi"))
                .andExpect(jsonPath("$.data[0].cycles[0].sale.campaign.nameEn").value("Holiday Sale"))
                .andExpect(jsonPath("$.data[0].cycles[0].sale.campaign.startsAt").value("2026-12-04T17:00:00Z"))
                .andExpect(jsonPath("$.data[0].cycles[0].sale.campaign.endsAt").value("2027-01-05T16:59:00Z"));
        for (int i = 0; i < prices.length; i++) {
            result.andExpect(jsonPath("$.data[0].cycles[" + i + "].sale.percent").value((int) prices[i][2]));
        }
    }
}
