package com.flowcortex.workflow.application.advideo;

import com.flowcortex.workflow.api.AdVideoDraft;
import java.util.List;

/** The clip prompts of a product film: one per scene the member wrote, in that order. */
final class AdVideoFilmPrompts {

    /** Below the provider's 2,500 so that the note of a redo still fits behind the prompt. */
    static final int MAX_CHARS = 1_900;

    private static final String RULES = "Rules: the product in the reference pictures keeps its exact shape, "
            + "proportions and colour in every frame. Use the pictures as references for the product, not as the "
            + "opening frame. Add no text, captions, logos, price, promotion or speech. One continuous landscape shot "
            + "with smooth camera movement.";

    private AdVideoFilmPrompts() {
    }

    static List<String> of(AdVideoDraft draft) {
        if (draft.sceneTexts() == null) {
            return List.of();
        }
        return draft.sceneTexts().stream()
                .map(scene -> prompt(draft.productName(), draft.description(), scene))
                .toList();
    }

    private static String prompt(String productName, String description, String scene) {
        String head = "Product: " + productName + "\nAbout the product: ";
        String tail = "\nScene: " + scene + "\n" + RULES;
        return head + shortened(description, MAX_CHARS - head.length() - tail.length()) + tail;
    }

    /** At most {@code limit} chars, cut after a whole word when there is one. */
    private static String shortened(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
        int space = text.lastIndexOf(' ', end);
        return text.substring(0, space > 0 ? space : end).stripTrailing();
    }
}
