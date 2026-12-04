package com.flowcortex.credit.api;

import java.math.BigDecimal;
import java.util.List;

/** Reads and changes the per-model text prices held on the rate card under {@link TextCall#REF}. */
public interface TextPrices {

    /**
     * The prices active now of each model, in the order given; an empty list answers empty without a read.
     * A model with no active row in a direction carries null for it.
     */
    List<TextModelPrices> pricesOf(List<TextModel> models);

    /**
     * Sets the price of one direction of a model from now: the open row ends and a new one starts at the same
     * instant. The same price and markup as the active row write nothing and answer that row. Throws
     * {@link TextPriceConflictException} when the model's rows already overlap now or a concurrent change wins.
     */
    TextPrice change(TextModel model, TextDirection direction, BigDecimal creditsPerMillion, BigDecimal markupPct);
}
