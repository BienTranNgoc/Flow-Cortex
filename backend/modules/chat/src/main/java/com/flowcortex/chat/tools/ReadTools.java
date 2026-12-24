package com.flowcortex.chat.tools;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.ChatWorkflowView;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.RunHistoryService;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.api.WorkflowEstimates;
import com.flowcortex.workflow.api.WorkflowService;
import com.flowcortex.workflow.api.runhistory.RunHistoryFilter;
import com.flowcortex.workflow.api.runhistory.RunHistoryItem;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The READ tools that answer questions about workflows and runs. Every lookup goes through a port that already
 * scopes it to the member, and an id the member may not see answers {@code not-found}, the same as an id that does
 * not exist, so nothing leaks.
 */
final class ReadTools {

    static final int MAX_RUNS = 20;
    static final int MAX_PRODUCT_NAME_CHARS = 200;
    static final int MAX_DESCRIPTION_CHARS = 4000;
    static final int MAX_CTA_CHARS = 500;
    static final int MAX_PRICE_CHARS = 200;
    static final int MAX_PROMOTION_CHARS = 500;

    private final WorkflowService workflows;
    private final WorkflowEstimates estimates;
    private final RunHistoryService history;
    private final JsonMapper json;

    ReadTools(WorkflowService workflows, WorkflowEstimates estimates, RunHistoryService history, JsonMapper json) {
        this.workflows = workflows;
        this.estimates = estimates;
        this.history = history;
        this.json = json;
    }

    /** The member's newest runs, optionally of one status. */
    ToolResult listMyRuns(ToolContext context, JsonNode args) {
        JsonNode status = args.path("status");
        String wanted = status.isString() && !status.asString().isBlank() ? status.asString() : null;
        ArrayNode runs = json.createArrayNode();
        for (RunHistoryItem item : history.list(context.ownerId(),
                new RunHistoryFilter(wanted, null, null, null, false), 0, MAX_RUNS).items()) {
            ObjectNode run = runs.addObject();
            run.put("id", item.id().toString());
            run.put("workflowName", item.workflowName());
            run.put("status", item.status());
            run.put("startedAt", item.startedAt().toString());
        }
        ObjectNode result = json.createObjectNode();
        result.set("runs", runs);
        return new ToolResult(result.toString(), false);
    }

    /** What a workflow needs from the member, as {@code propose_run} takes it. */
    ToolResult workflowInputs(ToolContext context, JsonNode args) {
        Optional<ChatWorkflowView> workflow = visible(context, args);
        if (workflow.isEmpty()) {
            return notFound();
        }
        ArrayNode inputs = json.createArrayNode();
        switch (workflow.get().inputKind()) {
            case "form" -> workflow.get().inputFields().forEach(field -> formField(inputs, field));
            case "image" -> input(inputs, "images", "image", true, "1 to " + ChatTools.MAX_IMAGES
                    + " images; the latest ones the member attached in the conversation are used automatically.");
            case "document" -> input(inputs, "document", "file", true, "One PDF, DOCX or XLSX file. It cannot be "
                    + "attached in chat: the member starts this workflow from its own page.");
            case "ad_video" -> {
                input(inputs, "images", "image", true, "1 to " + ChatTools.MAX_AD_VIDEO_IMAGES
                        + (AdVideoWorkflow.startsOnOwnPageOnly(workflow.get().id())
                                ? " product images. This video cannot be started from chat yet: the member starts this "
                                        + "workflow from its own page."
                                : " product images; the latest ones the member attached in the conversation are used "
                                        + "automatically."));
                input(inputs, "productName", "text", true, "The product name, up to " + MAX_PRODUCT_NAME_CHARS
                        + " characters.");
                input(inputs, "description", "text", true, "What the product is, up to " + MAX_DESCRIPTION_CHARS
                        + " characters.");
                input(inputs, "cta", "text", false, "The call to action, up to " + MAX_CTA_CHARS + " characters.");
                input(inputs, "price", "text", false, "The price as shown, up to " + MAX_PRICE_CHARS
                        + " characters.");
                input(inputs, "promotion", "text", false, "A promotion, up to " + MAX_PROMOTION_CHARS
                        + " characters.");
            }
            default -> input(inputs, "inputText", "text", true, "The text the workflow works on, 1 to "
                    + ChatTools.MAX_TEXT_INPUT_CHARS + " characters.");
        }
        ObjectNode result = json.createObjectNode();
        result.put("workflowId", workflow.get().id().toString());
        result.put("workflowName", workflow.get().name());
        result.set("inputs", inputs);
        return new ToolResult(result.toString(), false);
    }

    /** The credit cost of one run of a workflow, in total and per step. */
    ToolResult runEstimate(ToolContext context, JsonNode args) {
        Optional<ChatWorkflowView> workflow = visible(context, args);
        if (workflow.isEmpty()) {
            return notFound();
        }
        if (workflow.get().estimatedCredits() == null) {
            ObjectNode unavailable = json.createObjectNode();
            unavailable.put("error", "estimate-unavailable");
            unavailable.put("message", "Credits are switched off, so a run has no price.");
            return new ToolResult(unavailable.toString(), false);
        }
        WorkflowEstimateView estimate;
        try {
            estimate = estimates.estimateOf(context.ownerId(), workflow.get().id());
        } catch (NotFoundException e) {
            return notFound();
        }
        ObjectNode result = json.createObjectNode();
        result.put("workflowId", workflow.get().id().toString());
        result.put("workflowName", workflow.get().name());
        result.put("totalCredits", estimate.totalCredits());
        ArrayNode steps = result.putArray("steps");
        estimate.steps().forEach(line -> {
            ObjectNode step = steps.addObject();
            step.put("order", line.stepOrder());
            step.put("type", line.type());
            step.put("credits", line.credits());
        });
        return new ToolResult(result.toString(), false);
    }

    /** The workflow the call names, when the member can see it; the catalog is the member's visible set. */
    private Optional<ChatWorkflowView> visible(ToolContext context, JsonNode args) {
        UUID id;
        try {
            id = UUID.fromString(args.path("workflowId").asString(""));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        return workflows.listChatCatalog(context.ownerId()).stream().filter(view -> view.id().equals(id))
                .findFirst();
    }

    /** One field of an input form; its answer goes into {@code values} of the proposal under {@code name}. */
    private void formField(ArrayNode inputs, InputField field) {
        String help = field.help() == null ? "" : " " + field.help();
        input(inputs, field.key(), field.type(), field.required(), field.takesFile()
                ? field.label() + "." + help + " A file cannot be sent in chat: the member starts this workflow from "
                        + "its own page."
                : field.label() + "." + help + " Send it in values.");
        ObjectNode input = (ObjectNode) inputs.get(inputs.size() - 1);
        if (!field.options().isEmpty()) {
            input.set("options", json.valueToTree(field.options()));
        }
        if (field.defaultValue() != null) {
            input.put("default", field.defaultValue());
        }
        if (field.maxLength() != null) {
            input.put("maxLength", field.maxLength());
        }
        if (field.min() != null) {
            input.put("min", field.min());
        }
        if (field.max() != null) {
            input.put("max", field.max());
        }
    }

    private void input(ArrayNode inputs, String name, String type, boolean required, String description) {
        ObjectNode input = inputs.addObject();
        input.put("name", name);
        input.put("type", type);
        input.put("required", required);
        input.put("description", description);
    }

    private ToolResult notFound() {
        ObjectNode result = json.createObjectNode();
        result.put("error", "not-found");
        return new ToolResult(result.toString(), false);
    }
}
