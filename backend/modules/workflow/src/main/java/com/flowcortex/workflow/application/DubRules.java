package com.flowcortex.workflow.application;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.domain.DubRule;
import com.flowcortex.workflow.infrastructure.DubRuleRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A member's wording memory: at most one remembered wording per Chinese phrase, and the pairs they declined. */
@Service
public class DubRules {

    private static final int MOST_REMEMBERED = 200;

    private final DubRuleRepository rules;
    private final WorkflowRunRepository runs;
    private final Clock clock;

    DubRules(DubRuleRepository rules, WorkflowRunRepository runs, Clock clock) {
        this.rules = rules;
        this.runs = runs;
        this.clock = clock;
    }

    public record Rule(UUID id, String zh, String vi, boolean declined, Instant createdAt) {

        private static Rule of(DubRule rule) {
            return new Rule(rule.getId(), rule.getZh(), rule.getVi(), rule.isDeclined(), rule.getCreatedAt());
        }
    }

    /** Everything stored for the member, newest first. */
    public List<Rule> list(UUID ownerId) {
        return rules.findByOwnerIdOrderByCreatedAtDescIdDesc(ownerId).stream().map(Rule::of).toList();
    }

    /** What the run's owner remembered, newest first. */
    List<WordingPair> rememberedByOwnerOf(UUID runId) {
        return runs.findById(runId)
                .map(run -> rules.findByOwnerIdAndDeclinedFalseOrderByCreatedAtDescIdDesc(run.getOwnerId()))
                .orElse(List.of()).stream()
                .map(rule -> new WordingPair(rule.getZh(), rule.getVi())).toList();
    }

    /**
     * Remembers the pair, or declines it. {@code replace} drops another wording remembered for the phrase.
     * @throws UnprocessableEntityException {@code WORDING_LENGTH}, {@code WORDING_NOT_ALLOWED} or {@code MEMORY_FULL}
     * @throws ConflictException if another wording is remembered for the phrase and {@code replace} is false
     */
    @Transactional
    public Rule save(UUID ownerId, String zh, String vi, boolean declined, boolean replace) {
        WordingPair pair = DubRuleCheck.normalized(zh, vi);
        requireAllowed(pair);
        if (!declined) {
            Optional<DubRule> current = rules.findByOwnerIdAndZhAndDeclinedFalse(ownerId, pair.zh());
            if (current.isPresent()) {
                DubRule remembered = current.get();
                if (remembered.getVi().equals(pair.vi())) {
                    return Rule.of(remembered);
                }
                if (!replace) {
                    throw new ConflictException("Already remembered as \"" + remembered.getVi() + "\".");
                }
                rules.deleteOwned(remembered.getId(), ownerId);
            } else if (rules.countByOwnerIdAndDeclinedFalse(ownerId) >= MOST_REMEMBERED) {
                // shortcut: phrases saved at the same moment can pass the limit; lock per owner if it must be exact
                throw new UnprocessableEntityException(
                        "Your memory is full (" + MOST_REMEMBERED + "). Delete one to add another.", "MEMORY_FULL");
            }
        }
        try {
            rules.upsert(new DubRule(UUID.randomUUID(), ownerId, pair.zh(), pair.vi(), declined, clock.instant()));
        } catch (DataIntegrityViolationException e) {
            throw changedElsewhere();
        }
        return rules.findByOwnerIdAndZhAndVi(ownerId, pair.zh(), pair.vi()).map(Rule::of)
                .orElseThrow(DubRules::changedElsewhere);
    }

    /** @throws NotFoundException if there is no such rule or it isn't the caller's */
    public void delete(UUID ownerId, UUID id) {
        if (rules.deleteOwned(id, ownerId) == 0) {
            throw new NotFoundException("Wording not found: " + id);
        }
    }

    private static void requireAllowed(WordingPair pair) {
        DubRuleCheck.Refusal refusal = DubRuleCheck.refusal(pair);
        if (refusal == DubRuleCheck.Refusal.LENGTH) {
            throw new UnprocessableEntityException(
                    "Use a Chinese phrase of 2 to 12 characters and wording of up to 40 characters.",
                    "WORDING_LENGTH");
        }
        if (refusal == DubRuleCheck.Refusal.NOT_ALLOWED) {
            throw new UnprocessableEntityException("This looks like a price, number or name. Those change between "
                    + "videos, so they can't be saved.", "WORDING_NOT_ALLOWED");
        }
    }

    private static ConflictException changedElsewhere() {
        return new ConflictException("This phrase was just changed in another tab. Reload and try again.");
    }
}
