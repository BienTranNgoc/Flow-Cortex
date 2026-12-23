package com.flowcortex.billing.catalog;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.flowcortex.billing.catalog.CatalogueReader.CycleRow;
import com.flowcortex.billing.catalog.CatalogueReader.PlanRow;
import com.flowcortex.billing.catalog.CatalogueReader.SaleRow;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;

/** The tiers on sale, in order. Holds no version id and nothing that depends on the caller. */
record PlanListResponse(@Schema(requiredMode = RequiredMode.REQUIRED) List<PlanItem> data) {

    /** One tier with the cycles it is sold on; {@code cycles} is empty while no version is on sale. */
    record PlanItem(
            @Schema(requiredMode = RequiredMode.REQUIRED) String id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String nameEn,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String taglineVi,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String taglineEn,
            @Schema(requiredMode = RequiredMode.REQUIRED) PlanMarketingFeatures marketingFeatures,
            @JsonProperty("isPopular") @Schema(requiredMode = RequiredMode.REQUIRED) boolean isPopular,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<PlanCycle> cycles) {
    }

    /** The marketing bullets in both languages. */
    record PlanMarketingFeatures(
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> vi,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> en) {
    }

    /** One billing cycle of a tier: its list price in whole đồng, the monthly credits and the running sale. */
    record PlanCycle(
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"monthly", "yearly"}) String billingCycle,
            @Schema(requiredMode = RequiredMode.REQUIRED) long priceVnd,
            @Schema(requiredMode = RequiredMode.REQUIRED) long includedCreditsPerMonth,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"object", "null"}) PlanSale sale) {
    }

    /** A sale price, the whole percent it takes off the list price, and its campaign. */
    record PlanSale(
            @Schema(requiredMode = RequiredMode.REQUIRED) long priceVnd,
            @Schema(requiredMode = RequiredMode.REQUIRED) int percent,
            @Schema(requiredMode = RequiredMode.REQUIRED) PlanCampaign campaign) {
    }

    /** The campaign of a sale; it runs from {@code startsAt} to {@code endsAt}, both included. */
    record PlanCampaign(
            @Schema(requiredMode = RequiredMode.REQUIRED) String slug,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) String nameEn,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant startsAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant endsAt) {
    }

    static PlanListResponse from(List<PlanRow> rows) {
        return new PlanListResponse(rows.stream().map(PlanListResponse::item).toList());
    }

    private static PlanItem item(PlanRow row) {
        return new PlanItem(row.id(), row.name(), row.nameEn(), row.taglineVi(), row.taglineEn(),
                new PlanMarketingFeatures(row.marketing().vi(), row.marketing().en()), row.popular(),
                row.cycles().stream().map(PlanListResponse::cycle).toList());
    }

    private static PlanCycle cycle(CycleRow row) {
        return new PlanCycle(row.billingCycle(), row.priceVnd(), row.includedCreditsPerMonth(),
                row.sale() == null ? null : sale(row.priceVnd(), row.sale()));
    }

    private static PlanSale sale(long listPriceVnd, SaleRow row) {
        // Percent off, rounded half up, in whole numbers.
        int percent = (int) ((200 * (listPriceVnd - row.priceVnd()) + listPriceVnd) / (2 * listPriceVnd));
        return new PlanSale(row.priceVnd(), percent,
                new PlanCampaign(row.slug(), row.name(), row.nameEn(), row.startsAt(), row.endsAt()));
    }
}
