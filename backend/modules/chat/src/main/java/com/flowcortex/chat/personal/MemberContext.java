package com.flowcortex.chat.personal;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.MemoryFactStore;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import com.flowcortex.onboarding.api.OnboardingProfile;
import com.flowcortex.onboarding.api.OnboardingProfiles;
import com.flowcortex.workflow.api.CompletedRuns;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * What the chat knows about the member when it answers: stored onboarding answers, the stage, the member's own
 * instructions and, while remembering is on for everyone and for the member, the newest remembered facts. Each
 * part is read on its own and a part that cannot be read is left out, so the turn runs as it would without it. A
 * line is logged per failed part with the exception type only: nothing member-derived reaches a log.
 */
@Component("chatMemberContext")
public class MemberContext {

    private static final Logger LOG = LoggerFactory.getLogger(MemberContext.class);

    private final JdbcTemplate jdbcTemplate;
    private final OnboardingProfiles onboarding;
    private final CompletedRuns runHistory;
    private final InstructionStore instructions;
    private final MemoryFactStore facts;
    private final ChatMemorySwitch memorySwitch;
    private final ChatMemoryProperties memoryProperties;

    MemberContext(JdbcTemplate jdbcTemplate, OnboardingProfiles onboarding, CompletedRuns runHistory,
            InstructionStore instructions, MemoryFactStore facts, ChatMemorySwitch memorySwitch,
            ChatMemoryProperties memoryProperties) {
        this.jdbcTemplate = jdbcTemplate;
        this.onboarding = onboarding;
        this.runHistory = runHistory;
        this.instructions = instructions;
        this.facts = facts;
        this.memorySwitch = memorySwitch;
        this.memoryProperties = memoryProperties;
    }

    /**
     * The member block of the instruction for a turn of {@code conversationId}; empty when there is nothing to say.
     * Settles the conversation's stage on the first turn that reads a non-neutral one.
     */
    public String block(UUID ownerId, UUID conversationId) {
        Read<Optional<OnboardingProfile>> profile = read("onboarding", () -> onboarding.find(ownerId));
        Stage stage = conversationStage(ownerId, conversationId, profile);
        Read<Optional<String>> wishes = read("instructions", () -> instructions.find(ownerId));
        List<Fact> remembered = remembered(ownerId);
        return MemberBlock.render(profile.readable() ? profile.value().orElse(null) : null, stage,
                wishes.readable() ? wishes.value().orElse("") : "", remembered);
    }

    /** The member's stage now, for the greeting of a conversation that does not exist yet; never settles anything. */
    public Stage stage(UUID ownerId) {
        return classify(ownerId, read("onboarding", () -> onboarding.find(ownerId)));
    }

    private Stage conversationStage(UUID ownerId, UUID conversationId, Read<Optional<OnboardingProfile>> profile) {
        Read<Optional<String>> stored = read("stage", () -> storedStage(conversationId));
        if (!stored.readable()) {
            return Stage.NEUTRAL;
        }
        if (stored.value().isPresent()) {
            return parse(stored.value().get());
        }
        Stage computed = classify(ownerId, profile);
        if (computed == Stage.NEUTRAL) {
            return Stage.NEUTRAL;
        }
        Read<Stage> settled = read("stage", () -> settle(conversationId, computed));
        return settled.readable() ? settled.value() : Stage.NEUTRAL;
    }

    private Stage classify(UUID ownerId, Read<Optional<OnboardingProfile>> profile) {
        Read<Boolean> completedRun = read("stage", () -> runHistory.hasCompletedRun(ownerId));
        Read<Optional<Instant>> completedAt = profile.readable()
                ? Read.of(profile.value().map(OnboardingProfile::completedAt))
                : Read.unreadable();
        return StageRule.classify(completedRun, completedAt);
    }

    /** Writes the stage unless another write got there first, and returns the value the row holds afterwards. */
    private Stage settle(UUID conversationId, Stage computed) {
        jdbcTemplate.update("UPDATE chat_conversation SET member_stage = ? WHERE id = ? AND member_stage IS NULL",
                computed.wire(), conversationId);
        return storedStage(conversationId).map(MemberContext::parse).orElse(computed);
    }

    private Optional<String> storedStage(UUID conversationId) {
        return Optional.ofNullable(jdbcTemplate.query("SELECT member_stage FROM chat_conversation WHERE id = ?",
                rs -> rs.next() ? rs.getString(1) : null, conversationId));
    }

    private List<Fact> remembered(UUID ownerId) {
        if (!memorySwitch.enabled()) {
            return List.of();
        }
        Read<List<Fact>> found = read("memory", () -> facts.optedOut(ownerId) ? List.of()
                : facts.newest(ownerId, memoryProperties.factsPerTurn()));
        return found.readable() ? found.value() : List.of();
    }

    private static Stage parse(String stored) {
        return Stage.valueOf(stored.toUpperCase(Locale.ROOT));
    }

    private static <T> Read<T> read(String part, Supplier<T> source) {
        try {
            return Read.of(source.get());
        } catch (RuntimeException e) {
            LOG.warn("chat.personal part={} outcome=read_failed error={}", part, e.getClass().getSimpleName());
            return Read.unreadable();
        }
    }
}
