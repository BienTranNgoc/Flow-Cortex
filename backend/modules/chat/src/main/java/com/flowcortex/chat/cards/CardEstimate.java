package com.flowcortex.chat.cards;

import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.OptionalLong;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The price and the expiry a run card carries: {@code estimate} ({@code totalCredits} and one line per step) and
 * {@code expiresAt}. Both are optional in the stored card, so a card from before they existed, and a card
 * proposed while credits are off, stay confirmable.
 */
public final class CardEstimate {

    /** How long a proposed card may be confirmed. */
    public static final Duration LIFETIME = Duration.ofMinutes(30);

    private CardEstimate() {
    }

    /** The {@code estimate} member of a card, from the workflow estimate service's answer. */
    public static ObjectNode node(JsonMapper json, WorkflowEstimateView estimate) {
        ObjectNode node = json.createObjectNode();
        node.put("totalCredits", estimate.totalCredits());
        ArrayNode steps = node.putArray("steps");
        estimate.steps().forEach(line -> {
            ObjectNode step = steps.addObject();
            step.put("order", line.stepOrder());
            step.put("type", line.type());
            step.put("credits", line.credits());
        });
        return node;
    }

    /** The total the card was priced at; empty for a card without an estimate. */
    public static OptionalLong totalOf(JsonNode card) {
        JsonNode total = card.path("estimate").path("totalCredits");
        return total.isIntegralNumber() ? OptionalLong.of(total.asLong()) : OptionalLong.empty();
    }

    /** When the card stops being confirmable; empty for a card without an expiry. */
    public static Optional<Instant> expiresAt(JsonNode card) {
        JsonNode expires = card.path("expiresAt");
        if (!expires.isString()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(expires.asString()));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
