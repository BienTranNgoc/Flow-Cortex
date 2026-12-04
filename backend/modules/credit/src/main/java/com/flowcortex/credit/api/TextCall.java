package com.flowcortex.credit.api;

import java.util.ArrayList;
import java.util.List;

/** Builds the rate lines of one text call, to be priced through {@link CreditAccounts#estimateLines}. */
public final class TextCall {

    /** The rate-card ref every text price carries; the model is the row's model key. */
    public static final String REF = "text";

    private TextCall() {
    }

    /** One line per direction that consumed tokens, input first; no tokens at all gives no lines. */
    public static List<RateLine> lines(TextModel model, long tokensIn, long tokensOut) {
        if (tokensIn < 0 || tokensOut < 0) {
            throw new IllegalArgumentException("token counts must not be negative");
        }
        List<RateLine> lines = new ArrayList<>(2);
        if (tokensIn > 0) {
            lines.add(line(model, TextDirection.IN,
                    new RateQuantity(null, null, null, null, null, null, tokensIn, null, null)));
        }
        if (tokensOut > 0) {
            lines.add(line(model, TextDirection.OUT,
                    new RateQuantity(null, null, null, null, null, null, null, tokensOut, null)));
        }
        return List.copyOf(lines);
    }

    private static RateLine line(TextModel model, TextDirection direction, RateQuantity quantity) {
        return new RateLine(REF, direction.unit(), model.providerKey(), model.modelKey(), null, quantity);
    }
}
