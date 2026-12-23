package com.flowcortex.workflow.application;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.application.provider.DubProperties;
import com.flowcortex.workflow.domain.DubRule;
import com.flowcortex.workflow.domain.DubRuleSuggestion;
import com.flowcortex.workflow.infrastructure.DubRuleRepository;
import com.flowcortex.workflow.infrastructure.DubRuleSuggestionRepository;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** The wording {@link WordingSuggester} found in a run, with what its owner decided; reading never asks the AI. */
@Service
public class WordingSuggestions {

    public enum Status {
        @JsonProperty("none") NONE,
        @JsonProperty("looking") LOOKING,
        @JsonProperty("ready") READY,
        @JsonProperty("failed") FAILED
    }

    /** {@code current} is the wording remembered now for the phrase, or {@code null}. */
    public record Pair(String zh, String vi, String current, boolean declined) {
    }

    public record Suggestions(Status status, List<Pair> pairs) {
    }

    private final ObjectMapper json = new ObjectMapper();
    private final WorkflowRunRepository runs;
    private final ReviewTaskRepository reviewTasks;
    private final DubRuleRepository rules;
    private final DubRuleSuggestionRepository suggestions;
    private final LlmSlots llm;
    private final DubProperties dub;
    private final Clock clock;

    WordingSuggestions(WorkflowRunRepository runs, ReviewTaskRepository reviewTasks, DubRuleRepository rules,
            DubRuleSuggestionRepository suggestions, LlmSlots llm, DubProperties dub, Clock clock) {
        this.runs = runs;
        this.reviewTasks = reviewTasks;
        this.rules = rules;
        this.suggestions = suggestions;
        this.llm = llm;
        this.dub = dub;
        this.clock = clock;
    }

    /** @throws NotFoundException if the run doesn't exist or isn't the caller's */
    public Suggestions get(UUID ownerId, UUID runId) {
        if (runs.findByIdAndOwnerId(runId, ownerId).isEmpty()) {
            throw new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId));
        }
        Optional<DubRuleSuggestion> stored = suggestions.findById(runId);
        if (stored.isEmpty()) {
            return new Suggestions(isLooking(runId) ? Status.LOOKING : Status.NONE, List.of());
        }
        if (stored.get().isFailed()) {
            return new Suggestions(Status.FAILED, List.of());
        }
        List<DubRule> known = rules.findByOwnerIdOrderByCreatedAtDescIdDesc(ownerId);
        return new Suggestions(Status.READY,
                Arrays.stream(pairs(stored.get())).map(pair -> withState(pair, known)).toList());
    }

    private boolean isLooking(UUID runId) {
        return WordingSuggester.available(dub, llm) && reviewTasks.findByRunId(runId).stream()
                .anyMatch(task -> WordingSuggester.isOpen(task, llm, clock)
                        && !WordingSuggester.edits(task).isEmpty());
    }

    private static Pair withState(WordingPair pair, List<DubRule> known) {
        String current = known.stream().filter(rule -> !rule.isDeclined() && rule.getZh().equals(pair.zh()))
                .map(DubRule::getVi).findFirst().orElse(null);
        boolean declined = known.stream().anyMatch(rule -> rule.isDeclined() && rule.getZh().equals(pair.zh())
                && rule.getVi().equals(pair.vi()));
        return new Pair(pair.zh(), pair.vi(), current, declined);
    }

    private WordingPair[] pairs(DubRuleSuggestion stored) {
        try {
            return json.readValue(stored.getPairs(), WordingPair[].class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The stored suggestions of run " + stored.getRunId() + " are not readable");
        }
    }
}
