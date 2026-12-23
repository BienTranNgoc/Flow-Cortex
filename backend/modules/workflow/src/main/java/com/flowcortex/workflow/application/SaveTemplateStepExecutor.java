package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * {@code save_template} — writes its input to the data store of the run's own workflow as a {@code template} entry
 * that a {@code load_template} step reads. Only a run of the workflow's owner may write, so a member running a
 * shared workflow never changes it. A retry replaces the same entry.
 */
@Component
class SaveTemplateStepExecutor implements StepExecutor {

    static final String TYPE = "save_template";
    static final String NOT_OWNER = "save_template_not_owner";
    static final String INVALID = "save_template_invalid";
    static final int MAX_KEY_LENGTH = 100;

    private static final ObjectMapper JSON = DataStoreJson.mapper();

    private final WorkflowRunRepository runs;
    /** Lazy: the store's write access reads the step registry this executor is listed in. */
    private final ObjectProvider<WorkflowDataStore> dataStore;

    SaveTemplateStepExecutor(WorkflowRunRepository runs, ObjectProvider<WorkflowDataStore> dataStore) {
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

    static String fault(String config) {
        JsonNode key = WorkStepConfig.parse(config).get("key");
        return key != null && key.isTextual() && key.textValue().length() <= MAX_KEY_LENGTH
                && DataStoreRules.check(key.textValue(), null, JSON.createObjectNode(), true, 0) != null
                ? "key may hold only letters, digits, '.', '_' and '-'" : null;
    }

    @Override
    public String execute(StepContext context) {
        String key = WorkStepConfig.require(TYPE, context.config()).get("key").textValue();
        JsonNode template = templateOf(context.input());
        WorkflowRun run = runs.findById(context.runId())
                .orElseThrow(() -> new StepFailedException(INVALID, "The run of this step could not be found."));
        try {
            WorkflowDataStore.Entry saved = dataStore.getObject().put(Caller.member(run.getOwnerId()),
                    run.getWorkflowId(), key, template, "template");
            return JSON.createObjectNode().put("template", saved.key()).put("sizeBytes", saved.sizeBytes())
                    .toString();
        } catch (UnprocessableEntityException e) {
            throw new StepFailedException(INVALID, "The template was not saved: it is too large, holds a value the "
                    + "store refuses, or the store is full.", e);
        } catch (NotFoundException | LocalizedStatusException e) {
            throw new StepFailedException(NOT_OWNER, "Only the workflow's owner can save a template to it.", e);
        }
    }

    /** A template as it is; any other JSON object as the template's data; plain text under {@code text}. */
    private static JsonNode templateOf(String input) {
        if (input == null || input.isBlank() || "null".equals(input.strip())) {
            throw new StepFailedException(INVALID, "The step has no input to save as a template.");
        }
        JsonNode parsed;
        try {
            parsed = JSON.readTree(input);
        } catch (JsonProcessingException e) {
            parsed = null;
        }
        if (parsed != null && TemplateLoad.shapeFault(parsed) == null) {
            return parsed;
        }
        ObjectNode template = JSON.createObjectNode();
        template.set("data", parsed instanceof ObjectNode object ? object
                : JSON.createObjectNode().put("text", input));
        if (TemplateLoad.shapeFault(template) != null) {
            throw new StepFailedException(INVALID, "The step input cannot be saved as a template.");
        }
        return template;
    }
}
