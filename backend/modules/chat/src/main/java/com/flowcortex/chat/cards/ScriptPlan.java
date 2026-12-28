package com.flowcortex.chat.cards;

import com.flowcortex.chat.web.ChatProblemException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import jakarta.validation.ConstraintViolationException;
import java.util.LinkedHashMap;
import java.util.Map;

/** The scene plan a script card is priced and started as. */
final class ScriptPlan {

    private static final int MAX_NARRATION_CHARS = 300;

    private ScriptPlan() {
    }

    /**
     * A silent card sends no narration, and a scene sends only the picture source it uses now.
     * @throws ChatProblemException 400 {@code chat-card-invalid} on {@code title}, {@code scenes} or {@code card}
     *         while the script cannot run yet
     */
    static ComposedVideoPlan of(ScriptCard card) {
        boolean silent = ScriptCard.SILENT.equals(card.audio());
        try {
            return ComposedVideoPlan.of(card.title(), ComposedVideoPlan.Audio.valueOf(card.audio()),
                    card.scenes().stream().map(scene -> scene(scene, silent)).toList());
        } catch (ConstraintViolationException e) {
            throw ChatProblemException.cardInvalid(errors(e));
        }
    }

    /**
     * The quote itself when every step has a price.
     * @throws ChatProblemException 400 {@code chat-card-invalid} on {@code card} otherwise: no total could be agreed
     *         to, because a start refuses such a quote whatever the member agreed to
     */
    static WorkflowEstimateView priced(WorkflowEstimateView quote) {
        if (!quote.complete()) {
            throw ChatProblemException.cardInvalid(
                    Map.of("card", new LocalizedMessage("chat.card.script.priceUnavailable")));
        }
        return quote;
    }

    private static ComposedVideoPlan.Scene scene(ScriptCard.Scene scene, boolean silent) {
        boolean photo = ScriptCard.SOURCE_PHOTO.equals(scene.source());
        return new ComposedVideoPlan.Scene(silent ? "" : scene.narration(), photo ? scene.uploadId() : null,
                photo ? null : scene.picture());
    }

    private static Map<String, LocalizedMessage> errors(ConstraintViolationException e) {
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        e.getConstraintViolations().forEach(violation -> {
            String path = violation.getPropertyPath().toString();
            if (path.startsWith("title")) {
                errors.put("title", new LocalizedMessage("chat.card.script.title.notReady",
                        ScriptCard.MAX_TITLE_CHARS));
            } else if (path.startsWith("scenes")) {
                errors.put("scenes", new LocalizedMessage("chat.card.script.scenes.notReady", MAX_NARRATION_CHARS));
            } else {
                errors.put("card", new LocalizedMessage("chat.card.field.invalid"));
            }
        });
        return errors;
    }
}
