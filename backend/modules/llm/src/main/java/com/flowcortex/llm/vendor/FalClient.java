package com.flowcortex.llm.vendor;

import com.flowcortex.llm.vendor.VendorCall.Classified;
import com.flowcortex.llm.vendor.VendorFailure.Reason;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * fal.ai over {@link VendorHttp}: queue {@code submit} / {@code status} / {@code poll} / {@code result}, and sync
 * {@code run}, every call signed {@code Authorization: Key <key>}. Reference images travel inside the JSON body as
 * {@code data:} URIs, so there is no storage upload. Each call takes an optional attempt count (default 3 for a
 * transient failure; 1 opts out of any retry). The key is never part of a failure detail or a log line.
 */
public final class FalClient {

    /** Where the queue and the sync endpoint live, and how long one queue call may take. */
    public record Settings(String queueBase, String syncBase, Duration queueCallDeadline) {

        public static final Settings PRODUCTION = new Settings("https://queue.fal.run", "https://fal.run",
                Duration.ofSeconds(30));
    }

    /** The queue states a request can be waiting in; {@code FAILED} and {@code ERROR} are failures. */
    public enum JobState {
        IN_QUEUE,
        IN_PROGRESS,
        COMPLETED
    }

    /** A queued request: its id and the two URLs fal answered the submit with. */
    public record Job(String requestId, String statusUrl, String responseUrl) {
    }

    /** A result's parsed JSON body and its response headers (names lower-cased). */
    public record FalResult(JsonNode body, Map<String, List<String>> headers) {

        public Optional<String> header(String name) {
            List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
            return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.get(0));
        }
    }

    /** Fetches of a result fal answered 422 for, and the pause between them. */
    static final int RESULT_FETCH_ATTEMPTS = 6;

    static final Duration RESULT_FETCH_PAUSE = Duration.ofMillis(1500);

    private static final Logger LOG = LoggerFactory.getLogger(FalClient.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*(/[A-Za-z0-9][A-Za-z0-9._-]*)*");

    private static final int UNPROCESSABLE = 422;

    private final VendorHttp http;

    private final String authorization;

    private final Settings settings;

    private final List<String> queueHosts;

    private final List<String> syncHosts;

    private final Clock clock;

    private final VendorHttp.Sleeper sleeper;

    public FalClient(VendorHttp http, String apiKey) {
        this(http, apiKey, Settings.PRODUCTION, Clock.systemUTC(), Thread::sleep);
    }

    /** {@code clock} and {@code sleeper} measure and pass the poll interval; tests drive both. */
    public FalClient(VendorHttp http, String apiKey, Settings settings, Clock clock, VendorHttp.Sleeper sleeper) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("fal api key is blank");
        }
        this.http = Objects.requireNonNull(http, "http");
        this.authorization = "Key " + apiKey;
        this.settings = settings;
        this.queueHosts = List.of(URI.create(settings.queueBase()).getHost());
        this.syncHosts = List.of(URI.create(settings.syncBase()).getHost());
        this.clock = clock;
        this.sleeper = sleeper;
    }

    public VendorResult<Job> submit(String model, String json) {
        return submit(model, json, VendorCall.DEFAULT_ATTEMPTS);
    }

    /** Queues {@code json} for {@code model}; the answer carries the request id and its status and result URLs. */
    public VendorResult<Job> submit(String model, String json, int attempts) {
        VendorCall call = post(settings.queueBase(), queueHosts, model, json, settings.queueCallDeadline(), attempts);
        return http.send(call).flatMap(FalClient::readSubmit);
    }

    public VendorResult<JobState> status(Job job) {
        return status(job, VendorCall.DEFAULT_ATTEMPTS, settings.queueCallDeadline());
    }

    /** One status read, outside any poll loop. */
    public VendorResult<JobState> status(Job job, int attempts) {
        return status(job, attempts, settings.queueCallDeadline());
    }

    private VendorResult<JobState> status(Job job, int attempts, Duration deadline) {
        VendorCall call = authorized(VendorCall.get(job.statusUrl(), queueHosts, deadline)).attempts(attempts)
                .errorClassifier(classifier(false));
        return http.send(call).flatMap(FalClient::readState);
    }

    public VendorResult<Job> poll(Job job, Duration interval, Duration deadline) {
        return poll(job, interval, deadline, VendorCall.DEFAULT_ATTEMPTS);
    }

    /**
     * Waits {@code interval} then reads the status, until {@code COMPLETED} (the job), {@code FAILED} or
     * {@code ERROR} (rejected), or {@code deadline} has passed (timeout; no status is read once it has).
     * {@code attempts} applies to each status read.
     */
    public VendorResult<Job> poll(Job job, Duration interval, Duration deadline, int attempts) {
        Instant limit = clock.instant().plus(deadline);
        while (true) {
            try {
                sleeper.sleep(interval);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return VendorResult.failed(Reason.VENDOR_UNAVAILABLE, "interrupted while polling");
            }
            Duration remaining = Duration.between(clock.instant(), limit);
            if (remaining.isZero() || remaining.isNegative()) {
                // The deadline passed while waiting: a read with no time left could only time out for real.
                return timedOut(job, deadline);
            }
            Duration callDeadline = remaining.compareTo(settings.queueCallDeadline()) < 0
                    ? remaining
                    : settings.queueCallDeadline();
            VendorResult<JobState> state = status(job, attempts, callDeadline);
            if (state instanceof VendorResult.Failed<JobState> failed) {
                return VendorResult.failed(failed.failure());
            }
            if (((VendorResult.Ok<JobState>) state).value() == JobState.COMPLETED) {
                return new VendorResult.Ok<>(job);
            }
            if (!clock.instant().isBefore(limit)) {
                return timedOut(job, deadline);
            }
        }
    }

    private static VendorResult<Job> timedOut(Job job, Duration deadline) {
        return VendorResult.failed(Reason.TIMEOUT, "job " + job.requestId() + " still running after "
                + deadline.toSeconds() + " s");
    }

    public VendorResult<FalResult> result(Job job) {
        return result(job, VendorCall.DEFAULT_ATTEMPTS);
    }

    /**
     * Fetches a completed job's result. fal can answer 422 for a moment after {@code COMPLETED}, so a 422 that names
     * no code is fetched again, {@value #RESULT_FETCH_ATTEMPTS} times in all; still 422 then is {@code NO_RESULT}.
     */
    public VendorResult<FalResult> result(Job job, int attempts) {
        VendorCall call = authorized(VendorCall.get(job.responseUrl(), queueHosts, settings.queueCallDeadline()))
                .attempts(attempts)
                .errorClassifier(classifier(true));
        VendorResult<VendorResponse> answer = null;
        for (int fetch = 1; fetch <= RESULT_FETCH_ATTEMPTS; fetch++) {
            answer = http.send(call);
            if (!(answer instanceof VendorResult.Failed<VendorResponse> failed) || !notYetMaterialized(failed.failure())
                    || fetch == RESULT_FETCH_ATTEMPTS) {
                break;
            }
            LOG.warn("fal result not ready: request {} fetch {}/{}", job.requestId(), fetch, RESULT_FETCH_ATTEMPTS);
            try {
                sleeper.sleep(RESULT_FETCH_PAUSE);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return VendorResult.failed(Reason.VENDOR_UNAVAILABLE, "interrupted while fetching the result");
            }
        }
        return answer.flatMap(FalClient::readResult);
    }

    public VendorResult<FalResult> run(String model, String json, Duration deadline) {
        return run(model, json, deadline, VendorCall.DEFAULT_ATTEMPTS);
    }

    /** One sync call to {@code model}; {@code deadline} bounds each attempt. */
    public VendorResult<FalResult> run(String model, String json, Duration deadline, int attempts) {
        VendorCall call = post(settings.syncBase(), syncHosts, model, json, deadline, attempts);
        return http.send(call).flatMap(FalClient::readResult);
    }

    private VendorCall post(String base, List<String> hosts, String model, String json, Duration deadline,
            int attempts) {
        if (model == null || !MODEL_ID.matcher(model).matches()) {
            throw new IllegalArgumentException("not a fal model id: " + model);
        }
        return authorized(VendorCall.post(base + "/" + model, hosts, deadline, "application/json",
                json.getBytes(StandardCharsets.UTF_8))).attempts(attempts).errorClassifier(classifier(false));
    }

    private VendorCall authorized(VendorCall call) {
        return call.header("Authorization", authorization);
    }

    private static boolean notYetMaterialized(VendorFailure failure) {
        return failure.reason() == Reason.NO_RESULT && String.valueOf(UNPROCESSABLE).equals(failure.vendorStatus())
                && failure.vendorCode().isEmpty();
    }

    /** fal 422: the body's {@code detail[0].type} decides; with no code, a result fetch reads it as "not ready". */
    private static VendorCall.ErrorClassifier classifier(boolean resultPhase) {
        return (status, body) -> {
            if (status != UNPROCESSABLE) {
                return Optional.empty();
            }
            String code = falCode(body);
            Reason reason = switch (code) {
                case "" -> resultPhase ? Reason.NO_RESULT : Reason.VENDOR_REJECTED;
                case "content_policy_violation" -> Reason.CONTENT_REFUSED;
                case "no_media_generated" -> Reason.NO_RESULT;
                default -> Reason.VENDOR_REJECTED;
            };
            return Optional.of(new Classified(reason, code));
        };
    }

    private static String falCode(byte[] body) {
        try {
            JsonNode detail = JSON.readTree(body).path("detail");
            return detail.isArray() ? detail.path(0).path("type").asString("") : "";
        } catch (JacksonException e) {
            return "";
        }
    }

    private static VendorResult<JsonNode> parse(VendorResponse response) {
        try {
            JsonNode node = JSON.readTree(response.body());
            return node.isObject() ? new VendorResult.Ok<>(node)
                    : VendorResult.failed(Reason.VENDOR_REJECTED, "fal answered something other than a JSON object");
        } catch (JacksonException e) {
            return VendorResult.failed(Reason.VENDOR_REJECTED, "fal answered a body that is not JSON");
        }
    }

    private static VendorResult<Job> readSubmit(VendorResponse response) {
        return parse(response).flatMap(node -> {
            String id = node.path("request_id").asString("");
            String statusUrl = node.path("status_url").asString("");
            String responseUrl = node.path("response_url").asString("");
            if (id.isBlank() || statusUrl.isBlank() || responseUrl.isBlank()) {
                return VendorResult.failed(Reason.VENDOR_REJECTED, "fal queued the request without an id or URLs");
            }
            return new VendorResult.Ok<>(new Job(id, statusUrl, responseUrl));
        });
    }

    private static VendorResult<JobState> readState(VendorResponse response) {
        return parse(response).flatMap(node -> {
            String state = node.path("status").asString("");
            return switch (state) {
                case "IN_QUEUE" -> new VendorResult.Ok<>(JobState.IN_QUEUE);
                case "IN_PROGRESS" -> new VendorResult.Ok<>(JobState.IN_PROGRESS);
                case "COMPLETED" -> new VendorResult.Ok<>(JobState.COMPLETED);
                case "FAILED", "ERROR" -> VendorResult.failed(new VendorFailure(Reason.VENDOR_REJECTED, state, "",
                        "fal job " + state.toLowerCase(Locale.ROOT)
                                + errorText(node.path("error").asString(""))));
                default -> VendorResult.failed(Reason.VENDOR_REJECTED, "fal answered an unknown status");
            };
        });
    }

    private static String errorText(String error) {
        return error.isBlank() ? "" : ": " + VendorRedaction.excerpt(error, 200, List.of());
    }

    private static VendorResult<FalResult> readResult(VendorResponse response) {
        return parse(response).flatMap(node -> new VendorResult.Ok<>(new FalResult(node, response.headers())));
    }
}
