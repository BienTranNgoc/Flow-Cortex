package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * {@code data_store.set} — writes one entry of the run's own workflow from the text in its config, or from its input
 * when the config has none. A JSON object or list is stored as {@code json}, anything else as {@code text}. Only a run
 * of the workflow's owner may write. Writes to one workflow take turns on its row lock, so the last one wins whole.
 */
@Component
class DataStoreSetStepExecutor implements StepExecutor {

    static final String TYPE = "data_store.set";
    static final String NOT_OWNER = "data_store_set_not_owner";
    static final String INVALID = "data_store_set_invalid";
    static final int MAX_TEXT_LENGTH = FixedTextStepExecutor.MAX_LENGTH;

    private static final ObjectMapper JSON = DataStoreJson.mapper();

    private final WorkflowRunRepository runs;
    /** Lazy: the store's write access reads the step registry this executor is listed in. */
    private final ObjectProvider<WorkflowDataStore> dataStore;

    DataStoreSetStepExecutor(WorkflowRunRepository runs, ObjectProvider<WorkflowDataStore> dataStore) {
        this.runs = runs;
        this.dataStore = dataStore;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Mode mode() {
        return Mode.INLINE;
    }

    @Override
    public Duration maxRuntime() {
        return FailStepExecutor.INLINE_MAX_RUNTIME;
    }

    /** What this step stores: its config's text, else its input. */
    private static String source(String config, String input) {
        String text = WorkStepConfig.text(WorkStepConfig.parse(config), "text");
        return text == null ? input : text;
    }

    @Override
    public String execute(StepContext context) {
        String key = WorkStepConfig.require(TYPE, context.config()).get("key").textValue();
        JsonNode value = valueOf(source(context.config(), context.input()));
        WorkflowRun run = runs.findById(context.runId())
                .orElseThrow(() -> new StepFailedException(INVALID, "The run of this step could not be found."));
        try {
            WorkflowDataStore.Entry saved = dataStore.getObject().put(Caller.member(run.getOwnerId()),
                    run.getWorkflowId(), key, value, value.isContainerNode() ? "json" : "text");
            return JSON.createObjectNode().put("key", saved.key()).put("dataType", saved.dataType())
                    .put("sizeBytes", saved.sizeBytes()).toString();
        } catch (UnprocessableEntityException e) {
            throw new StepFailedException(INVALID, "Entry '" + key + "' was not written: " + reason(e.getCode()), e);
        } catch (NotFoundException | LocalizedStatusException e) {
            throw new StepFailedException(NOT_OWNER, "Only a run started by the workflow's owner can write to its "
                    + "data store.", e);
        }
    }

    private static String reason(String code) {
        return switch (code) {
            case "DATA_STORE_VALUE_TOO_LARGE" ->
                    "the value is larger than " + DataStoreRules.MAX_VALUE_BYTES + " bytes.";
            case "DATA_STORE_QUOTA_EXCEEDED" ->
                    "the data store already holds its maximum of " + DataStoreRules.MAX_KEYS + " entries.";
            default -> "the value holds something the data store refuses.";
        };
    }

    private static JsonNode valueOf(String source) {
        if (source == null || source.isBlank()) {
            throw new StepFailedException(INVALID, "The step has no text and no input to write.");
        }
        JsonNode parsed;
        try {
            parsed = JSON.readTree(source);
        } catch (JsonProcessingException | NumberFormatException e) {
            // Jackson lets an exponent beyond ten digits escape as a NumberFormatException, not a parse error.
            return TextNode.valueOf(source);
        }
        return parsed.isContainerNode() ? parsed : TextNode.valueOf(source);
    }
}
