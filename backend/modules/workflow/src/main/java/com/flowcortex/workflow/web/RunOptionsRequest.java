package com.flowcortex.workflow.web;

import com.flowcortex.workflow.api.RunOptions;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The run's options as the member chose them; an omitted voice is {@code female}, and omitted or all-blank
 * {@code sales} is a plain dub.
 */
record RunOptionsRequest(
        @Schema(allowableValues = {"female", "male"}, defaultValue = "female")
        @Pattern(regexp = "female|male", message = "must be female or male") String voice,
        @Valid SalesRequest sales) {

    private static final String PRICE_RANGE = "Enter a price from 1.000 to 1.000.000.000 VND.";

    /** {@code price} is in whole VND. */
    record SalesRequest(
            @Size(max = 80, message = "Keep the product name to 80 characters.") String product,
            @Min(value = 1_000, message = PRICE_RANGE) @Max(value = 1_000_000_000, message = PRICE_RANGE) Long price,
            @Size(max = 80, message = "Keep the offer to 80 characters.") String offer) {

        private RunOptions.Sales toSales() {
            String named = text(product);
            String offered = text(offer);
            return named == null && price == null && offered == null ? null
                    : new RunOptions.Sales(named, price, offered);
        }

        private static String text(String typed) {
            return typed == null || typed.isBlank() ? null : typed.strip();
        }
    }

    RunOptions toOptions() {
        return new RunOptions(voice, sales == null ? null : sales.toSales());
    }
}
