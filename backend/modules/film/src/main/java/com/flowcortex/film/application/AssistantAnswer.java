package com.flowcortex.film.application;

import com.flowcortex.film.application.AssistantChoices.Choice;
import com.flowcortex.film.application.FilmAssistant.Kind;
import com.flowcortex.film.application.FilmAssistant.Proposal;
import com.flowcortex.film.domain.CardText;
import com.flowcortex.film.domain.ScriptCheck;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What an answer of the model comes to. Only its reply, the names it picked and its words are read; everything else of
 * a proposal comes from the {@link Choice} of that name.
 */
record AssistantAnswer(String reply, List<Proposal> proposals, List<Drop> drops) {

    static final int MAX_REPLY = 600;
    static final int MAX_PROPOSALS = 3;
    /** So that an answer without end fills no log line. */
    private static final int MAX_READ = 10;
    /** Where the model answers. */
    static final String ACTIONS = "actions";
    static final String PICK = "pick";
    static final String WORDS = "words";
    static final String REPLY = "reply";

    private static final Pattern CONTROLS = Pattern.compile("[\\p{Cc}&&[^\\n]]+");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * Why a proposal was left out. {@code NO_WORDS}: none, or none that the press would take. {@code WORDS_LEFT_OUT}:
     * the proposal stands, but the press takes none of the words written for it.
     */
    enum Reason {
        NOT_OFFERED, NO_WORDS, WORDS_LEFT_OUT, SAME_WORDS, SAME_ITEM, TOO_MANY
    }

    /** What was left out; {@code kind} is {@code null} when the model named no kind there is. */
    record Drop(Kind kind, Reason reason) {

        @Override
        public String toString() {
            return kind + ":" + reason;
        }
    }

    /** The words as a press of this kind keeps them, {@code null} when there are none. */
    private record Words(String text, boolean usable) {
    }

    /** Without the words, so that no log line holds them. */
    @Override
    public String toString() {
        return "AssistantAnswer[proposals=" + proposals.size() + ", drops=" + drops + "]";
    }

    /** Empty for an answer that is no object or has no reply. */
    static Optional<AssistantAnswer> read(String json, List<Choice> choices) {
        JsonNode answer;
        try {
            answer = JSON.readTree(json);
        } catch (JacksonException unreadable) {
            return Optional.empty();
        }
        String reply = ScriptCheck.cut(CONTROLS.matcher(text(answer, REPLY)).replaceAll(" ").strip(), MAX_REPLY);
        if (reply.isEmpty()) {
            return Optional.empty();
        }
        List<Proposal> proposals = new ArrayList<>();
        List<Drop> drops = new ArrayList<>();
        for (JsonNode action : answer.path(ACTIONS)) {
            if (proposals.size() + drops.size() >= MAX_READ) {
                break;
            }
            String pick = text(action, PICK).strip();
            Choice choice = choices.stream().filter(it -> it.name().equals(pick)).findFirst().orElse(null);
            if (choice == null) {
                drops.add(new Drop(kind(pick), Reason.NOT_OFFERED));
                continue;
            }
            String written = text(action, WORDS);
            Words words = words(choice, written);
            Reason reason = reason(choice, words, proposals);
            if (reason == null) {
                proposals.add(new Proposal(choice.kind(), choice.id(), words.text(), choice.after()));
                if (words.text() == null && !written.isBlank()) {
                    drops.add(new Drop(choice.kind(), Reason.WORDS_LEFT_OUT));
                }
            } else {
                drops.add(new Drop(choice.kind(), reason));
            }
        }
        return Optional.of(new AssistantAnswer(reply, List.copyOf(proposals), List.copyOf(drops)));
    }

    private static Words words(Choice choice, String written) {
        if (choice.kind() == Kind.CARD) {
            CardText card = CardText.of(written);
            return new Words(card.text(), card.broken().isEmpty());
        }
        String typed = choice.most() == 0 ? "" : ScriptCheck.typed(written, choice.most());
        return typed.isEmpty() ? new Words(null, !choice.kind().needsWords()) : new Words(typed, true);
    }

    /** Why the proposal is left out beside those {@code taken}, or {@code null} when it is not. */
    private static Reason reason(Choice choice, Words words, List<Proposal> taken) {
        if (taken.stream().anyMatch(it -> it.kind() == choice.kind() && Objects.equals(it.id(), choice.id()))) {
            return Reason.SAME_ITEM;
        }
        if (!words.usable()) {
            return Reason.NO_WORDS;
        }
        // Other capitals are another text on a card, and the same change everywhere else.
        if (words.text() != null && (choice.kind() == Kind.CARD ? words.text().equals(choice.inUse())
                : words.text().equalsIgnoreCase(choice.inUse()))) {
            return Reason.SAME_WORDS;
        }
        return taken.size() == MAX_PROPOSALS ? Reason.TOO_MANY : null;
    }

    private static Kind kind(String pick) {
        return Arrays.stream(Kind.values()).filter(kind -> pick.startsWith(kind.name() + " ")).findFirst()
                .orElse(null);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : "";
    }
}
