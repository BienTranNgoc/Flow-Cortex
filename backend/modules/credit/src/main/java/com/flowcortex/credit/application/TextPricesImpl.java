package com.flowcortex.credit.application;

import com.flowcortex.credit.api.TextDirection;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.credit.api.TextModelPrices;
import com.flowcortex.credit.api.TextPrice;
import com.flowcortex.credit.api.TextPriceConflictException;
import com.flowcortex.credit.api.TextPrices;
import com.flowcortex.credit.domain.RateCard;
import com.flowcortex.credit.infrastructure.RateBookRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class TextPricesImpl implements TextPrices {

    private final RateBookRepository rates;
    private final Clock clock;

    TextPricesImpl(RateBookRepository rates, Clock clock) {
        this.rates = rates;
        this.clock = clock;
    }

    @Override
    public List<TextModelPrices> pricesOf(List<TextModel> models) {
        if (models.isEmpty()) {
            return List.of();
        }
        List<RateCard> rows = rates.findTextCards(models);
        Instant now = Instant.now(clock);
        return models.stream()
                .map(model -> new TextModelPrices(model, active(rows, model, TextDirection.IN, now),
                        active(rows, model, TextDirection.OUT, now)))
                .toList();
    }

    @Override
    @Transactional
    public TextPrice change(TextModel model, TextDirection direction, BigDecimal creditsPerMillion,
            BigDecimal markupPct) {
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        List<RateCard> live = rates.lockLiveTextRows(model, direction.unit(), now);
        TextPriceChange.Decision decision = TextPriceChange.decide(live, now, creditsPerMillion, markupPct);
        return switch (decision) {
            case TextPriceChange.Conflict refused -> throw conflict(model, direction);
            case TextPriceChange.Unchanged unchanged -> price(unchanged.open());
            case TextPriceChange.Replace replace -> {
                if (rates.closeRow(replace.openId(), replace.at()) == 0) {
                    throw conflict(model, direction);
                }
                yield insert(model, direction, creditsPerMillion, markupPct, replace.at());
            }
            case TextPriceChange.Insert first -> insert(model, direction, creditsPerMillion, markupPct, first.at());
        };
    }

    private TextPrice insert(TextModel model, TextDirection direction, BigDecimal price, BigDecimal markup,
            Instant from) {
        try {
            return price(rates.insertTextRow(model, direction.unit(), price, markup, from));
        } catch (DuplicateKeyException concurrent) {
            throw new TextPriceConflictException("A concurrent change of the " + direction.wire() + " price of "
                    + model.modelKey() + " won");
        }
    }

    private static TextPriceConflictException conflict(TextModel model, TextDirection direction) {
        return new TextPriceConflictException("The " + direction.wire() + " price of " + model.modelKey()
                + " cannot change: its rows overlap now or another change won");
    }

    private static TextPrice active(List<RateCard> rows, TextModel model, TextDirection direction, Instant now) {
        List<RateCard> key = rows.stream()
                .filter(row -> row.unit() == direction.unit()
                        && row.provider().equals(model.providerKey())
                        && Objects.equals(row.model(), model.modelKey()))
                .toList();
        return RateSelection.active(key, now, null).map(TextPricesImpl::price).orElse(null);
    }

    private static TextPrice price(RateCard row) {
        return new TextPrice(row.id(), row.creditsPerUnit(), row.markupPct(), row.effectiveFrom());
    }
}
