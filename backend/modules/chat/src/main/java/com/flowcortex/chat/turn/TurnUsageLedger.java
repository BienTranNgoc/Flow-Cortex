package com.flowcortex.chat.turn;

import com.flowcortex.chat.turn.TurnStore.Stuck;
import com.flowcortex.chat.turn.TurnUsage.State;
import com.flowcortex.llm.api.LlmTextCosts;
import java.math.BigDecimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The {@code chat_turn_usage} table: one row per turn that asked a model, keyed by its answer message. The turn
 * has already ended when a row is written, so nothing here throws: a row that cannot be written is logged.
 */
@Component("chatTurnUsageLedger")
class TurnUsageLedger {

    /** The outcome of a turn whose answer nobody kept: its row was deleted, or the sweeper had ended it. */
    static final String DISCARDED = "discarded";

    private static final Logger LOG = LoggerFactory.getLogger(TurnUsageLedger.class);

    private final JdbcTemplate jdbcTemplate;
    private final LlmTextCosts costs;

    TurnUsageLedger(JdbcTemplate jdbcTemplate, LlmTextCosts costs) {
        this.jdbcTemplate = jdbcTemplate;
        this.costs = costs;
    }

    /**
     * Records what the runner knows of the turn. A row the sweeper wrote first keeps its outcome and takes the
     * tokens. A turn that never reached a model has nothing to record.
     */
    void record(TurnJob job, String outcome, String errorCode, TurnUsage usage) {
        try {
            if (usage.model() == null) {
                return;
            }
            boolean counted = usage.state() != State.UNKNOWN;
            jdbcTemplate.update("INSERT INTO chat_turn_usage (turn_id, member_id, conversation_id, model_key, outcome, "
                    + "error_code, usage_state, input_tokens, output_tokens, cost_credits) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (turn_id) DO UPDATE SET "
                    + "model_key = EXCLUDED.model_key, usage_state = EXCLUDED.usage_state, "
                    + "input_tokens = EXCLUDED.input_tokens, output_tokens = EXCLUDED.output_tokens, "
                    + "cost_credits = EXCLUDED.cost_credits",
                    job.assistantId(), job.ownerId(), job.conversationId(), usage.model(), outcome, errorCode,
                    usage.state().wire(), counted ? usage.inputTokens() : null,
                    counted ? usage.outputTokens() : null, counted ? cost(usage) : null);
        } catch (RuntimeException e) {
            LOG.error("chat.usage outcome=write_failed turn={}", job.assistantId(), e);
        }
    }

    /** Records a turn its instance never ended; only the outcome is set on a row the runner already wrote. */
    void recordSwept(Stuck stuck) {
        try {
            jdbcTemplate.update("INSERT INTO chat_turn_usage (turn_id, member_id, conversation_id, outcome, "
                    + "error_code, usage_state) VALUES (?, ?, ?, 'failed', 'timeout', 'unknown') "
                    + "ON CONFLICT (turn_id) DO UPDATE SET outcome = EXCLUDED.outcome, "
                    + "error_code = EXCLUDED.error_code", stuck.messageId(), stuck.ownerId(),
                    stuck.conversationId());
        } catch (RuntimeException e) {
            LOG.error("chat.usage outcome=write_failed turn={}", stuck.messageId(), e);
        }
    }

    /** Null when the model has no price or the prices cannot be read; the tokens are kept either way. */
    private BigDecimal cost(TurnUsage usage) {
        try {
            return costs.credits(usage.model(), usage.inputTokens(), usage.outputTokens()).orElse(null);
        } catch (RuntimeException e) {
            LOG.warn("chat.usage outcome=price_unreadable model={} error={}", usage.model(),
                    e.getClass().getSimpleName());
            return null;
        }
    }
}
