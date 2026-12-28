package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmStyle;
import com.flowcortex.film.domain.Script;
import com.flowcortex.film.domain.ScriptCheck;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Writes a script in two passes, a writer and a reviewer. An answer of either that breaks a rule is asked for once
 * more with the rule named; no script leaves here that both passes and the check have not accepted. The story goes
 * to the models' provider; nothing about the member does.
 */
@Component
class ScriptWriter {

    static final String WRITER_SLOT = "film-writer";
    static final String REVIEWER_SLOT = "film-reviewer";

    sealed interface Outcome {

        record Written(Script script) implements Outcome {
        }

        record Broken(List<String> rules) implements Outcome {
        }

        record Failed(FilmFailure failure) implements Outcome {
        }
    }

    /** One answer: its text and judgement, or why there is none to judge. */
    private record Answer(String json, ScriptCheck.Result result, FilmFailure failure) {

        boolean broken() {
            return failure == null && !result.broken().isEmpty();
        }
    }

    private final LlmSlots llm;
    private final Duration worstCase;

    /** Stops the startup, naming the slot, when one is not configured. */
    ScriptWriter(LlmSlots llm) {
        this.llm = llm;
        this.worstCase = llm.jsonWorstCase(WRITER_SLOT).plus(llm.jsonWorstCase(REVIEWER_SLOT)).multipliedBy(2);
    }

    /** Whether both models can be reached. */
    boolean available() {
        return llm.canServe(WRITER_SLOT) && llm.canServe(REVIEWER_SLOT);
    }

    /** The longest {@link #write} may wait on the models. */
    Duration worstCase() {
        return worstCase;
    }

    /** The writer alone sees the member's pictures and says which character or place is drawn from which. */
    Outcome write(Film.Input input, FilmStyle style, List<Voice> voices, FilmReferences.Given pictures) {
        Answer draft = ask(WRITER_SLOT, ScriptInstructions.WRITER, input, style, voices, pictures, "", List.of());
        if (draft.broken()) {
            draft = ask(WRITER_SLOT, ScriptInstructions.WRITER, input, style, voices, pictures, draft.json(),
                    draft.result().broken());
        }
        Outcome ended = ended(draft);
        if (ended != null) {
            return ended;
        }
        String script = draft.json();
        FilmReferences.Given none = FilmReferences.Given.NOTHING;
        Answer review = ask(REVIEWER_SLOT, ScriptInstructions.REVIEWER, input, style, voices, none, script,
                List.of());
        if (review.broken()) {
            review = ask(REVIEWER_SLOT, ScriptInstructions.REVIEWER, input, style, voices, none,
                    review.json().isEmpty() ? script : review.json(), review.result().broken());
        }
        ended = ended(review);
        return ended != null ? ended
                : new Outcome.Written(review.result().script().withReferencesOf(draft.result().script()));
    }

    /** The outcome of an answer that gave no accepted script, or {@code null} when it did. */
    private static Outcome ended(Answer answer) {
        if (answer.failure() != null) {
            return new Outcome.Failed(answer.failure());
        }
        return answer.broken() ? new Outcome.Broken(answer.result().broken()) : null;
    }

    private Answer ask(String slot, String instruction, Film.Input input, FilmStyle style, List<Voice> voices,
            FilmReferences.Given pictures, String script, List<String> broken) {
        int given = pictures.references().size();
        LlmJsonResult result = llm.generateJson(new LlmSlotRequest(slot, instruction,
                ScriptInstructions.material(input, style, voices, pictures.references(), script, broken),
                given == 0 ? ScriptSchema.SCHEMA : ScriptSchema.WITH_PICTURES, null, null, null, pictures.images()));
        return switch (result) {
            case LlmJsonResult.Answered answered ->
                    new Answer(answered.json(), ScriptCheck.check(answered.json(), given), null);
            case LlmJsonResult.Blocked blocked -> none(FilmFailure.STORY_REFUSED);
            case LlmJsonResult.Failed failed -> switch (failed.kind()) {
                case UNUSABLE -> new Answer("", ScriptCheck.check(""), null);
                case REJECTED -> none(FilmFailure.WRITER_UNAVAILABLE);
                case TIMEOUT, UPSTREAM, UNREACHABLE, QUOTA_EXCEEDED -> none(FilmFailure.WRITER_BUSY);
            };
        };
    }

    private static Answer none(FilmFailure failure) {
        return new Answer("", null, failure);
    }
}
