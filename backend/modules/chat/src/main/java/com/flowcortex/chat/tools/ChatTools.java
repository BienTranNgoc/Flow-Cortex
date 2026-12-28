package com.flowcortex.chat.tools;

import com.flowcortex.chat.cards.Attachment;
import com.flowcortex.chat.cards.CardEstimate;
import com.flowcortex.chat.cards.CardFields;
import com.flowcortex.chat.cards.CardStore;
import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.script.VideoScriptWriter;
import com.flowcortex.chat.turn.ChatEvents;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.ChatWorkflowView;
import com.flowcortex.workflow.api.AdVideoDraft;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.CheckedAnswers;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.RunHistoryService;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.api.WorkflowEstimates;
import com.flowcortex.workflow.api.WorkflowRunService;
import com.flowcortex.workflow.api.WorkflowService;
import jakarta.validation.ConstraintViolationException;
import java.time.Clock;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Runs the functions the model may call; what they are and who may call them is in {@link ChatToolsConfig}.
 * Arguments are untrusted model output: every id is parsed, every value is
 * validated here, and every lookup is scoped to the member. {@code propose_run} and {@code draft_video_script}
 * only ever store a card; no tool starts a run.
 */
@Component("chatTools")
public class ChatTools {

    static final String FIND_WORKFLOWS = "find_workflows";
    static final String PROPOSE_RUN = "propose_run";
    static final String RUN_STATUS = "run_status";
    static final String LIST_MY_RUNS = "list_my_runs";
    static final String GET_WORKFLOW_INPUTS = "get_workflow_inputs";
    static final String RUN_ESTIMATE = "run_estimate";
    public static final String DRAFT_VIDEO_SCRIPT = "draft_video_script";

    static final int MAX_FOUND = 20;
    static final int MAX_IMAGES = 10;
    static final int MAX_AD_VIDEO_IMAGES = 3;
    static final int MAX_TEXT_INPUT_CHARS = 10_000;
    static final String ASPECT_RATIO = "9:16";

    private static final Logger LOG = LoggerFactory.getLogger(ChatTools.class);

    private final WorkflowService workflows;
    private final WorkflowRunService runs;
    private final WorkflowEstimates estimates;
    private final CardStore cards;
    private final ChatEvents events;
    private final JsonMapper json;
    private final Clock clock;
    private final ReadTools readTools;
    private final ScriptTool scriptTool;

    ChatTools(WorkflowService workflows, WorkflowRunService runs, WorkflowEstimates estimates,
            RunHistoryService history, CardStore cards, ChatEvents events, JsonMapper json, Clock clock,
            VideoScriptWriter writer) {
        this.workflows = workflows;
        this.runs = runs;
        this.estimates = estimates;
        this.cards = cards;
        this.events = events;
        this.json = json;
        this.clock = clock;
        this.readTools = new ReadTools(workflows, estimates, history, json);
        this.scriptTool = new ScriptTool(writer, cards, events, json);
    }

    /** Runs one call; every refusal and failure comes back as a JSON {@code error}, never as an exception. */
    public ToolResult call(ToolContext context, String name, String argsJson) {
        JsonNode args;
        try {
            args = argsJson == null || argsJson.isBlank() ? json.createObjectNode() : json.readTree(argsJson);
        } catch (JacksonException e) {
            return error("invalid-arguments", "The arguments are not valid JSON.");
        }
        try {
            return switch (name == null ? "" : name) {
                case FIND_WORKFLOWS -> findWorkflows(context, args);
                case PROPOSE_RUN -> proposeRun(context, args);
                case RUN_STATUS -> runStatus(context, args);
                case LIST_MY_RUNS -> readTools.listMyRuns(context, args);
                case GET_WORKFLOW_INPUTS -> readTools.workflowInputs(context, args);
                case RUN_ESTIMATE -> readTools.runEstimate(context, args);
                case DRAFT_VIDEO_SCRIPT -> scriptTool.draft(context, args);
                default -> error("unknown-tool", "There is no tool with that name.");
            };
        } catch (RuntimeException e) {
            LOG.error("chat.tool outcome=error tool={}", name, e);
            return error("tool-failed", "The tool could not be run right now.");
        }
    }

    private ToolResult findWorkflows(ToolContext context, JsonNode args) {
        List<String> words = Arrays.stream(text(args, "query").orElse("").toLowerCase(Locale.ROOT).split("\\s+"))
                .filter(word -> !word.isEmpty()).toList();
        ArrayNode found = json.createArrayNode();
        for (ChatWorkflowView view : workflows.listChatCatalog(context.ownerId())) {
            if (found.size() >= MAX_FOUND) {
                break;
            }
            if (words.isEmpty() || matches(view, words)) {
                ObjectNode item = found.addObject();
                item.put("id", view.id().toString());
                item.put("name", view.name());
                item.set("stepTypes", json.valueToTree(view.stepTypes()));
                item.put("inputKind", view.inputKind());
            }
        }
        ObjectNode result = json.createObjectNode();
        result.set("workflows", found);
        return new ToolResult(result.toString(), false);
    }

    private static boolean matches(ChatWorkflowView view, List<String> words) {
        String haystack = (view.name() + " " + String.join(" ", view.stepTypes())).toLowerCase(Locale.ROOT);
        return words.stream().anyMatch(haystack::contains);
    }

    private ToolResult proposeRun(ToolContext context, JsonNode args) {
        Optional<ChatWorkflowView> chosen = chosen(context, args);
        if (chosen.isEmpty()) {
            return refused("workflow_not_visible", "No such workflow is available to this member.", List.of());
        }
        ChatWorkflowView workflow = chosen.get();
        if (AdVideoWorkflow.MC_ID.equals(workflow.id())) {
            return refused("own_page", "MC videos cannot be started from chat yet. Say so plainly and tell the member "
                    + "to start it from the workflow's own page.", List.of());
        }
        List<Attachment> uploads = List.of();
        ObjectNode adVideo = null;
        String input = null;
        Map<String, String> values = null;
        Map<String, String> answers = Map.of();
        if ("form".equals(workflow.inputKind())) {
            if (workflow.inputFields().stream().anyMatch(InputField::takesFile)) {
                return refused("document", "This workflow's form asks for a file, which cannot be filled in from "
                        + "chat; tell the member to start it from the workflow's own page.", List.of());
            }
            CheckedAnswers checked = workflows.checkAnswers(workflow.inputFields(), answersIn(args.path("values")));
            if (!checked.errors().isEmpty()) {
                return refused("fields", "Some answers of the input form are missing or not valid; read the form with "
                        + "get_workflow_inputs and ask the member.", checked.errors().keySet().stream().toList());
            }
            values = checked.values();
            answers = checked.answers();
        } else if ("document".equals(workflow.inputKind())) {
            return refused("document", "This workflow starts with a PDF, DOCX or XLSX file, which cannot be attached "
                    + "in chat; tell the member to start it from the workflow's own page.", List.of());
        }
        if ("image".equals(workflow.inputKind())) {
            if (context.attachments().isEmpty() || context.attachments().size() > MAX_IMAGES) {
                return refused("attachments", "This workflow needs 1 to " + MAX_IMAGES
                        + " images, taken from the latest message with attached images; ask the member to attach that "
                        + "many.", List.of());
            }
            uploads = context.attachments();
        } else if ("ad_video".equals(workflow.inputKind())) {
            if (context.attachments().isEmpty() || context.attachments().size() > MAX_AD_VIDEO_IMAGES) {
                return refused("attachments", "Ad Video needs 1 to " + MAX_AD_VIDEO_IMAGES
                        + " product images, taken from the latest message with attached images; ask the member to "
                        + "attach that many.", List.of());
            }
            uploads = context.attachments();
            JsonNode raw = args.path("adVideo");
            String cta = text(raw, "cta").orElse(null);
            String price = text(raw, "price").orElse(null);
            String promotion = text(raw, "promotion").orElse(null);
            try {
                AdVideoDraft draft = AdVideoDraft.of(text(raw, "productName").orElse(null),
                        text(raw, "description").orElse(null), cta, price, promotion, ASPECT_RATIO);
                adVideo = json.createObjectNode();
                adVideo.put("productName", draft.productName());
                adVideo.put("description", draft.description());
                adVideo.put("cta", draft.cta());
                adVideo.put("price", draft.price());
                adVideo.put("promotion", draft.promotion());
            } catch (ConstraintViolationException e) {
                return refused("fields", "The product details are not valid: a name (up to 200 characters) and a "
                        + "description (up to 4000) are required; cta, price and promotion are optional.",
                        CardFields.refused(e, cta, price, promotion));
            }
        } else if (values == null) {
            input = text(args, "inputText").map(String::strip).orElse("");
            if (input.isEmpty() || input.codePointCount(0, input.length()) > MAX_TEXT_INPUT_CHARS) {
                return refused("input", "This workflow needs a text input of 1 to " + MAX_TEXT_INPUT_CHARS
                        + " characters.", List.of());
            }
        }

        ObjectNode card = json.createObjectNode();
        card.put("type", adVideo == null ? "run" : "ad_video");
        card.put("workflowId", workflow.id().toString());
        card.put("workflowName", workflow.name());
        card.set("uploads", json.valueToTree(uploads));
        card.put("input", input);
        card.set("adVideo", adVideo);
        if (values != null) {
            card.set("values", json.valueToTree(values));
            ArrayNode shown = card.putArray("answers");
            answers.forEach((label, answer) -> shown.addObject().put("label", label).put("value", answer));
        }
        card.put("estimatedCredits", workflow.estimatedCredits());
        estimateOf(context, workflow).ifPresent(estimate -> card.set("estimate", CardEstimate.node(json, estimate)));
        card.put("expiresAt", clock.instant().plus(CardEstimate.LIFETIME).toString());
        card.put("state", "pending");
        card.putNull("runId");
        Optional<StoredMessage> stored = cards.append(context.ownerId(), context.conversationId(), "card",
                card.toString());
        if (stored.isEmpty()) {
            return refused("conversation_gone", "The conversation no longer exists.", List.of());
        }
        announce(context.conversationId(), stored.get().id());
        ObjectNode result = json.createObjectNode();
        result.put("proposed", true);
        result.put("workflowName", workflow.name());
        result.put("message", "A confirmation card is now shown to the member. The run has NOT started; it starts "
                + "only when the member confirms.");
        return new ToolResult(result.toString(), true);
    }

    /** The model's {@code [{name, value}]} list as answers by field key; its schema language has no free-form object. */
    private static Map<String, Object> answersIn(JsonNode list) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (JsonNode entry : list) {
            text(entry, "name").ifPresent(name -> values.put(name, text(entry, "value").orElse("")));
        }
        return values;
    }

    /** The price to put on the card; empty while credits are off, or when the estimate cannot be read right now. */
    private Optional<WorkflowEstimateView> estimateOf(ToolContext context, ChatWorkflowView workflow) {
        if (workflow.estimatedCredits() == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(estimates.estimateOf(context.ownerId(), workflow.id()));
        } catch (RuntimeException e) {
            LOG.warn("chat.card outcome=estimate_unavailable error={}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private void announce(UUID conversationId, UUID messageId) {
        try {
            events.updated(conversationId, messageId);
        } catch (RuntimeException e) {
            LOG.warn("chat.card outcome=publish_failed", e);
        }
    }

    private Optional<ChatWorkflowView> chosen(ToolContext context, JsonNode args) {
        UUID id;
        try {
            id = UUID.fromString(text(args, "workflowId").orElse(""));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        return workflows.listChatCatalog(context.ownerId()).stream().filter(view -> view.id().equals(id))
                .findFirst();
    }

    private ToolResult runStatus(ToolContext context, JsonNode args) {
        UUID runId;
        try {
            runId = UUID.fromString(text(args, "runId").orElse(""));
        } catch (IllegalArgumentException e) {
            return error("not found", "No such run.");
        }
        RunView run;
        try {
            run = runs.getRun(context.ownerId(), runId);
        } catch (NotFoundException e) {
            return error("not found", "No such run.");
        }
        ObjectNode result = json.createObjectNode();
        result.put("status", run.status());
        ArrayNode steps = result.putArray("steps");
        run.steps().forEach(step -> {
            ObjectNode item = steps.addObject();
            item.put("order", step.stepOrder());
            item.put("type", step.type());
            item.put("status", step.status());
            if (step.progressPercent() == null) {
                item.putNull("progressPercent");
            } else {
                item.put("progressPercent", step.progressPercent());
            }
        });
        return new ToolResult(result.toString(), false);
    }

    private static Optional<String> text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? Optional.of(value.asString()) : Optional.empty();
    }

    private ToolResult error(String code, String message) {
        ObjectNode result = json.createObjectNode();
        result.put("error", code);
        result.put("message", message);
        return new ToolResult(result.toString(), false);
    }

    private ToolResult refused(String reason, String message, List<String> fields) {
        ObjectNode result = json.createObjectNode();
        result.put("error", "chat-card-invalid");
        result.put("reason", reason);
        result.put("message", message);
        if (!fields.isEmpty()) {
            result.set("fields", json.valueToTree(fields));
        }
        return new ToolResult(result.toString(), false);
    }
}
