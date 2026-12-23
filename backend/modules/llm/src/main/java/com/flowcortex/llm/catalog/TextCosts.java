package com.flowcortex.llm.catalog;

import com.flowcortex.credit.api.TextModel;
import com.flowcortex.credit.api.TextModelPrices;
import com.flowcortex.credit.api.TextPrice;
import com.flowcortex.credit.api.TextPrices;
import com.flowcortex.llm.api.LlmTextCosts;
import com.flowcortex.llm.api.ModelDescriptors;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class TextCosts implements LlmTextCosts {

    private static final int SCALE = 6;
    private static final int MILLION_POWER = 6;
    private static final int PERCENT_POWER = 2;

    private final ModelDescriptors descriptors;
    private final TextPrices prices;

    TextCosts(ModelDescriptors descriptors, TextPrices prices) {
        this.descriptors = descriptors;
        this.prices = prices;
    }

    @Override
    public Optional<BigDecimal> credits(String model, long inputTokens, long outputTokens) {
        return descriptors.describe(model).flatMap(described -> {
            TextModelPrices priced = prices.pricesOf(
                    List.of(new TextModel(described.providerKey(), described.id()))).getFirst();
            if ((inputTokens > 0 && priced.in() == null) || (outputTokens > 0 && priced.out() == null)) {
                return Optional.empty();
            }
            return Optional.of(cost(priced.in(), inputTokens).add(cost(priced.out(), outputTokens))
                    .setScale(SCALE, RoundingMode.HALF_UP));
        });
    }

    private static BigDecimal cost(TextPrice price, long tokens) {
        if (tokens == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal markup = BigDecimal.ONE.add(price.markupPct().movePointLeft(PERCENT_POWER));
        return price.creditsPerMillion().multiply(markup).multiply(BigDecimal.valueOf(tokens))
                .movePointLeft(MILLION_POWER);
    }
}
