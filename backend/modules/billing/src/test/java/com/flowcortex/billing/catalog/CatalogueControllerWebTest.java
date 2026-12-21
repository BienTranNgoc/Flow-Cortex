package com.flowcortex.billing.catalog;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.billing.catalog.CatalogueReader.CycleRow;
import com.flowcortex.billing.catalog.CatalogueReader.PlanRow;
import com.flowcortex.billing.catalog.CatalogueReader.TopupRow;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CatalogueControllerWebTest {

    private final CatalogueReader reader = mock(CatalogueReader.class);
    private final CatalogueTelemetry telemetry = new CatalogueTelemetry(new SimpleMeterRegistry());
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new CatalogueController(reader, telemetry)).build();

    @Test
    void plansAndTopupPackagesRoutesReturnMappedResponses() throws Exception {
        PlanRow plan = new PlanRow("pro", "Pro", "Pro EN", "Tag VI", "Tag EN",
                new MarketingCopy(List.of("Tính năng"), List.of("Feature")), true,
                List.of(new CycleRow("monthly", 199_000L, 500L)));
        UUID topupId = UUID.randomUUID();
        TopupRow topup = new TopupRow(topupId, "Gói nhỏ", "Small", "Mô tả", "Desc", "Hot", "Hot",
                50_000L, 100L, "small", 1);

        when(reader.readPlans()).thenReturn(List.of(plan));
        when(reader.readTopupPackages()).thenReturn(List.of(topup));

        mvc.perform(get("/api/v1/billing/plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("pro"))
                .andExpect(jsonPath("$.data[0].isPopular").value(true))
                .andExpect(jsonPath("$.data[0].cycles[0].priceVnd").value(199_000));

        mvc.perform(get("/api/v1/billing/topup-packages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(topupId.toString()))
                .andExpect(jsonPath("$.data[0].credits").value(100));
    }
}
