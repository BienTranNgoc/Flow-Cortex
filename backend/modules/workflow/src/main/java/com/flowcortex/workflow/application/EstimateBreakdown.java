package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.domain.WorkflowStep;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Splits a served definition's credit estimate into one line per step, each priced by {@link StepPricer}
 * the way the run start prices it: by its pins, with the per-run price of the step's type for what the pricer
 * leaves to it. A step that cannot be priced gets no number and marks the estimate incomplete.
 */
final class EstimateBreakdown {

    /** One step to price: the fields of a served step the pricer reads. */
    record Item(UUID id, int order, String type, String config) {

        static Item of(WorkflowStep step) {
            return new Item(step.getId(), step.getStepOrder(), step.getType(), step.getConfig());
        }
    }

    private EstimateBreakdown() {
    }

    /**
     * One line per item in the given order. {@code typePrices} is asked once for the distinct step types the
     * pricer left to a per-run price and answers the price of each type it can price; a type missing from the
     * answer leaves its step unpriced.
     */
    static WorkflowEstimateView of(List<Item> items, StepPricer pricer,
            Function<Collection<String>, Map<String, Long>> typePrices) {
        List<StepPricer.Priced> priced = items.stream()
                .map(item -> pricer.price(item.order(), item.type(), item.config())).toList();
        Set<String> types = new LinkedHashSet<>();
        priced.forEach(step -> types.addAll(step.leftoverTypes()));
        Map<String, Long> prices = types.isEmpty() ? Map.of() : typePrices.apply(types);
        List<WorkflowEstimateView.Line> lines = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            lines.add(new WorkflowEstimateView.Line(item.id(), item.order(), item.type(),
                    creditsOf(priced.get(i), prices)));
        }
        long total = lines.stream().map(WorkflowEstimateView.Line::credits).filter(credits -> credits != null)
                .mapToLong(Long::longValue).sum();
        return new WorkflowEstimateView(total, lines);
    }

    private static Long creditsOf(StepPricer.Priced step, Map<String, Long> prices) {
        if (!step.isPriced()) {
            return null;
        }
        long credits = step.credits();
        for (String type : step.leftoverTypes()) {
            Long price = prices.get(type);
            if (price == null) {
                return null;
            }
            credits += price;
        }
        return credits;
    }
}
