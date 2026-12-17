package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.LlmJsonRequest;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmTextRequest;
import com.flowcortex.llm.api.LlmTextResult;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.workflow.application.provider.DubProperties;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class LlmTextStepExecutor implements StepExecutor {

    private static final Logger LOG = LoggerFactory.getLogger(LlmTextStepExecutor.class);
    static final String TYPE = LlmTextConfig.TYPE;
    static final String ERROR_EMPTY_PROMPT = "EMPTY_PROMPT";
    static final String ERROR_MODEL_UNRESOLVED = "MODEL_UNRESOLVED";
    static final String ERROR_CONFIG_INVALID = "llm_config_invalid";

    private final ObjectMapper json = new ObjectMapper();
    private final LlmClient llmClient;
    private final ModelCatalog modelCatalog;
    private final LlmTextProperties properties;
    private final DubProperties dub;
    private final ObjectProvider<StepExecutor> executors;

    LlmTextStepExecutor(LlmClient llmClient, ModelCatalog modelCatalog, LlmTextProperties properties,
            DubProperties dub, ObjectProvider<StepExecutor> executors) {
        this.llmClient = llmClient;
        this.modelCatalog = modelCatalog;
        this.properties = properties;
        this.dub = dub;
        this.executors = executors;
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
    public Pool pool() {
        return Pool.PROVIDER;
    }

    @Override
    public boolean routesModel() {
        return true;
    }

    @Override
    public boolean chargesOnCompletion() {
        return true;
    }

    @Override
    public Duration maxRuntime() {
        return properties.maxRuntime();
    }

    @Override
    public Duration queueTimeout(Duration lease) {
        return lease.plus(dub.pool().queueWait(
                ConnectorCallStepExecutor.longestProviderRuntime(maxRuntime(), executors.stream())));
    }

    @Override
    public String execute(StepContext context) {
        LlmTextConfig.Result parsed = LlmTextConfig.parse(context.config());
        if (parsed.fault() != null) {
            LOG.info("LLM text step refused its config: stepOrder={}", context.stepOrder());
            throw new StepFailedException(ERROR_CONFIG_INVALID, "Invalid LLM text step configuration");
        }
        LlmTextConfig config = parsed.config();
        String prompt = promptOf(config, context.input());
        ModelResolution resolution = modelCatalog.resolve(config.resolveRequest(properties));
        if (!(resolution instanceof ModelResolution.Resolved resolved)) {
            String reason = resolution instanceof ModelResolution.Refused refused
                    ? refused.code().name()
                    : ModelResolution.Code.NO_MODEL.name();
            LOG.info("LLM text step could not resolve a model: reason={}", reason);
            throw new StepFailedException(ERROR_MODEL_UNRESOLVED,
                    "No model available for llm.text (" + reason + ")");
        }
        if ("json".equals(config.outputFormat())) {
            return executeJson(context, config, prompt, resolved);
        }
        return executeText(context, config, prompt, resolved);
    }

    private String executeText(StepContext context, LlmTextConfig config, String prompt,
            ModelResolution.Resolved resolved) {
        long startedAt = System.nanoTime();
        LlmTextResult result = llmClient.generateText(new LlmTextRequest(
                resolved.modelKey(), config.systemInstruction(), prompt,
                config.temperature(), config.maxOutputTokens()));
        long durationMs = (System.nanoTime() - startedAt) / 1_000_000;
        return switch (result) {
            case LlmTextResult.Answered answered -> {
                recordUsage(context, resolved, answered.inputTokens(), answered.outputTokens());
                String model = respondingModel(answered.model(), resolved.modelKey());
                LOG.info("LLM text step completed: model={} provider={} format=text inputTokens={} outputTokens={} "
                        + "durationMs={}", model, resolved.providerKey(), answered.inputTokens(),
                        answered.outputTokens(), durationMs);
                yield serializeOutput("text", answered.text(), model, resolved.providerKey(),
                        answered.inputTokens(), answered.outputTokens());
            }
            case LlmTextResult.Blocked ignored -> {
                LOG.info("LLM text step blocked: model={} provider={} format=text durationMs={}",
                        resolved.modelKey(), resolved.providerKey(), durationMs);
                throw new StepFailedException("provider_request_failed", "Provider blocked the request");
            }
            case LlmTextResult.Failed failed -> {
                LOG.info("LLM text step failed: model={} provider={} format=text kind={} durationMs={}",
                        resolved.modelKey(), resolved.providerKey(), failed.kind(), durationMs);
                throw mapFailure(failed.kind());
            }
        };
    }

    private String executeJson(StepContext context, LlmTextConfig config, String prompt,
            ModelResolution.Resolved resolved) {
        long startedAt = System.nanoTime();
        LlmJsonResult result = llmClient.generateJson(new LlmJsonRequest(
                resolved.modelKey(), config.systemInstruction(), prompt, config.responseSchemaJson(),
                config.temperature(), config.maxOutputTokens()));
        long durationMs = (System.nanoTime() - startedAt) / 1_000_000;
        return switch (result) {
            case LlmJsonResult.Answered answered -> {
                JsonNode parsedJson = parseAnswerJson(answered.json());
                recordUsage(context, resolved, answered.inputTokens(), answered.outputTokens());
                String model = respondingModel(answered.model(), resolved.modelKey());
                LOG.info("LLM text step completed: model={} provider={} format=json inputTokens={} outputTokens={} "
                        + "durationMs={}", model, resolved.providerKey(), answered.inputTokens(),
                        answered.outputTokens(), durationMs);
                yield serializeOutput("json", parsedJson, model, resolved.providerKey(),
                        answered.inputTokens(), answered.outputTokens());
            }
            case LlmJsonResult.Blocked ignored -> {
                LOG.info("LLM text step blocked: model={} provider={} format=json durationMs={}",
                        resolved.modelKey(), resolved.providerKey(), durationMs);
                throw new StepFailedException("provider_request_failed", "Provider blocked the request");
            }
            case LlmJsonResult.Failed failed -> {
                LOG.info("LLM text step failed: model={} provider={} format=json kind={} durationMs={}",
                        resolved.modelKey(), resolved.providerKey(), failed.kind(), durationMs);
                throw mapFailure(failed.kind());
            }
        };
    }

    private static String promptOf(LlmTextConfig config, String input) {
        if (config.prompt() != null && !config.prompt().isBlank()) {
            return config.prompt();
        }
        if (input != null && !input.isBlank()) {
            return input;
        }
        throw new StepFailedException(ERROR_EMPTY_PROMPT, "Prompt is empty");
    }

    private static void recordUsage(StepContext context, ModelResolution.Resolved resolved,
            int inputTokens, int outputTokens) {
        TextModel textModel = new TextModel(resolved.providerKey(), resolved.modelKey());
        context.recordCompletionRateLines(TextCall.lines(textModel, inputTokens, outputTokens));
    }

    private static String respondingModel(String answeredModel, String resolvedModel) {
        return answeredModel != null && !answeredModel.isBlank() ? answeredModel : resolvedModel;
    }

    private JsonNode parseAnswerJson(String rawJson) {
        try {
            return json.readTree(rawJson);
        } catch (JsonProcessingException e) {
            throw new StepFailedException("provider_response_invalid", "Provider returned invalid JSON");
        }
    }

    private String serializeOutput(String contentKey, Object contentValue, String model, String provider,
            int inputTokens, int outputTokens) {
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("inputTokens", inputTokens);
        usage.put("outputTokens", outputTokens);
        Map<String, Object> output = new LinkedHashMap<>();
        output.put(contentKey, contentValue);
        output.put("model", model);
        output.put("provider", provider);
        output.put("usage", usage);
        try {
            return json.writeValueAsString(output);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not write LLM text step output", e);
        }
    }

    private static StepFailedException mapFailure(LlmJsonResult.Kind kind) {
        return switch (kind) {
            case TIMEOUT -> new StepFailedException("provider_timeout", "LLM provider timed out");
            case QUOTA_EXCEEDED -> new StepFailedException("provider_quota_exceeded", "LLM provider quota exceeded");
            case UNREACHABLE, UPSTREAM -> new StepFailedException("provider_unavailable", "LLM provider unavailable");
            case REJECTED -> new StepFailedException("provider_request_failed", "LLM provider rejected the request");
            case UNUSABLE -> new StepFailedException("provider_response_invalid",
                    "LLM provider returned an unusable response");
        };
    }
}
