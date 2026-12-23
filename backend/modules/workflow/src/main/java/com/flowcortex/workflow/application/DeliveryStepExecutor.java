package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.application.DeliveryChannel.Attachment;
import com.flowcortex.workflow.application.DeliveryChannel.Message;
import com.flowcortex.workflow.application.DeliveryLedger.Outcome;
import com.flowcortex.workflow.application.DeliveryLedger.Permit;
import com.flowcortex.workflow.application.provider.DubProperties;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

/**
 * A delivery step: sends its message, or its input, to the run's owner over one {@link DeliveryChannel}. An attempt
 * sends at most once. When nobody can tell whether a message arrived the step fails and says so, and a retry that
 * sends again says it may be a repeat.
 */
class DeliveryStepExecutor implements StepExecutor {

    static final String SUFFIX = ".deliver";
    static final String TELEGRAM = "telegram" + SUFFIX;
    static final String EMAIL = "email" + SUFFIX;
    static final String SLACK = "slack" + SUFFIX;
    /** The message of the refusal for a channel that is switched off or has nothing to send with. */
    static final String SWITCHED_OFF = switchedOff().getDetailMessageCode();
    static final int MAX_MESSAGE = 4_000;
    static final int MAX_FILE_BYTES = 20 * 1024 * 1024;

    private static final Logger LOG = LoggerFactory.getLogger(DeliveryStepExecutor.class);
    /** One download and one upload of at most 20 MB each, and the margin. */
    private static final Duration MAX_RUNTIME = Duration.ofSeconds(120);
    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final DeliveryChannel channel;
    private final DeliveryLedger ledger;
    private final WorkflowRunRepository runs;
    private final RunStepRepository steps;
    private final MediaJobs mediaJobs;
    private final DubProperties dub;
    private final ObjectProvider<StepExecutor> executors;

    DeliveryStepExecutor(DeliveryChannel channel, DeliveryLedger ledger, WorkflowRunRepository runs,
            RunStepRepository steps, MediaJobs mediaJobs, DubProperties dub, ObjectProvider<StepExecutor> executors) {
        this.channel = channel;
        this.ledger = ledger;
        this.runs = runs;
        this.steps = steps;
        this.mediaJobs = mediaJobs;
        this.dub = dub;
        this.executors = executors;
    }

    @Override
    public String type() {
        return channel.name() + SUFFIX;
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
    public Duration maxRuntime() {
        return MAX_RUNTIME;
    }

    @Override
    public Duration queueTimeout(Duration lease) {
        return lease.plus(dub.pool().queueWait(
                ConnectorCallStepExecutor.longestProviderRuntime(MAX_RUNTIME, executors.stream())));
    }

    @Override
    public boolean available() {
        return channel.enabled();
    }

    @Override
    public LocalizedStatusException unavailableRefusal() {
        return switchedOff();
    }

    static LocalizedStatusException switchedOff() {
        return new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                new LocalizedMessage("workflow.deliveryDisabled"));
    }

    /** Whether a step of this type sends a message to the one running it. */
    static boolean delivers(String stepType) {
        return stepType != null && stepType.endsWith(SUFFIX);
    }

    @Override
    public String execute(StepContext context) {
        if (!channel.enabled()) {
            throw new StepFailedException("connector_turned_off", "Sending over this channel is switched off.");
        }
        JsonNode config = WorkStepConfig.require(type(), context.config());
        WorkflowRun run = runs.findById(context.runId())
                .orElseThrow(() -> new IllegalStateException("The run of a delivery step is gone"));
        UUID owner = run.getOwnerId();
        channel.requireReady(owner);
        Attachment file = config.path("attachFile").asBoolean(false) ? file(context) : null;
        String text = text(config, context.input(), file != null);
        if (text.isBlank() && file == null) {
            throw new StepFailedException("delivery_no_text", "The step has no text to send.");
        }

        Permit permit = ledger.begin(context, owner, channel.name(), channel.dailyLimit());
        switch (permit) {
            case ALREADY_SENT -> {
                return output(false).put("alreadySent", true).toString();
            }
            case UNCLEAR -> throw unclear(null);
            case LIMIT_REACHED -> throw new StepFailedException("delivery_daily_limit",
                    "The most messages this channel sends in a day were sent already.");
            default -> { }
        }
        boolean shortened = send(context, new Message(owner, run.getWorkflowId(), run.getId(),
                WorkStepConfig.text(config, "subject"), text, file));
        LOG.info("Delivered step {} of run {} over {}", context.stepOrder(), context.runId(), channel.name());
        ObjectNode output = output(true);
        if (file != null) {
            output.put("file", file.fileName());
        }
        if (shortened) {
            output.put("shortened", true);
        }
        if (permit == Permit.SEND_AGAIN) {
            output.put("mayRepeat", true);
        }
        if (permit == Permit.SEND_REPEAT) {
            output.put("repeat", true);
        }
        return output.toString();
    }

    private ObjectNode output(boolean sent) {
        return JSON.createObjectNode().put("channel", channel.name()).put("sent", sent);
    }

    private boolean send(StepContext context, Message message) {
        boolean shortened;
        try {
            shortened = channel.send(message);
        } catch (StepFailedException e) {
            ledger.finish(context, Outcome.FAILED);
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Delivery of step {} of run {} over {} ended without a clear answer: {}", context.stepOrder(),
                    context.runId(), channel.name(), e.getClass().getName());
            ledger.finish(context, Outcome.UNCLEAR);
            throw unclear(e);
        }
        ledger.finish(context, Outcome.SENT);
        return shortened;
    }

    private static StepFailedException unclear(Throwable cause) {
        return new StepFailedException("delivery_unclear",
                "Nobody confirmed the message, so it may or may not have arrived.", cause);
    }

    private static String text(JsonNode config, String input, boolean hasFile) {
        String message = WorkStepConfig.text(config, "message");
        if (message != null) {
            return message;
        }
        return hasFile && DeliveryText.isBareObject(input) ? "" : DeliveryText.readable(input);
    }

    /** The first file of the nearest earlier step that stored one; a JSON object is data, not a file to read. */
    private Attachment file(StepContext context) {
        MediaOutput stored = steps.findByRunIdOrderByStepOrderAsc(context.runId()).stream()
                .filter(step -> step.getStepOrder() < context.stepOrder()
                        && step.getStatus() == RunStepStatus.COMPLETED)
                .flatMap(step -> firstFile(step).stream())
                .reduce((earlier, later) -> later)
                .orElseThrow(() -> new StepFailedException("delivery_no_file", "No earlier step made a file."));
        if (stored.bytes() > MAX_FILE_BYTES) {
            throw tooLarge();
        }
        try (InputStream in = mediaJobs.openDownloadable(stored.bucket(), stored.objectKey())) {
            byte[] bytes = in.readNBytes(MAX_FILE_BYTES + 1);
            if (bytes.length > MAX_FILE_BYTES) {
                throw tooLarge();
            }
            return new Attachment(fileName(stored), stored.mime(), bytes);
        } catch (IOException | MediaStoreUnavailableException e) {
            LOG.warn("The file to deliver was not read from the store", e);
            throw new StepFailedException("store_unavailable", "Couldn't read the file to send", e);
        }
    }

    private Optional<MediaOutput> firstFile(RunStep step) {
        if (step.getOutputs() == null || step.getOutputs().isBlank()) {
            return Optional.empty();
        }
        try {
            List<MediaOutput> outputs = Arrays.asList(JSON.readValue(step.getOutputs(), MediaOutput[].class));
            return outputs.stream().filter(output -> mediaJobs.isDownloadable(output.bucket())
                    && !output.mime().startsWith("application/json")).findFirst();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The stored outputs of a step are not readable", e);
        }
    }

    /** An output of the media engine is named after its role, so the extension comes from its key. */
    private static String fileName(MediaOutput stored) {
        return stored.name().contains(".") ? stored.name()
                : stored.objectKey().substring(stored.objectKey().lastIndexOf('/') + 1);
    }

    private static StepFailedException tooLarge() {
        return new StepFailedException("delivery_file_too_large", "The file is too large to send.");
    }
}
