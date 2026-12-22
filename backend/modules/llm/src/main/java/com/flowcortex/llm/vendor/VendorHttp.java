package com.flowcortex.llm.vendor;

import com.flowcortex.llm.vendor.VendorCall.Classified;
import com.flowcortex.llm.vendor.VendorFailure.Reason;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one HTTP client every non-text vendor call goes through. It follows no redirect, takes its proxy from the JVM
 * settings the egress isolation configures, holds the whole call (attempts, backoff and body reads) inside its
 * deadline, stops reading a
 * body at its cap, and sends only to {@code https} URLs on hosts the caller declared. Transient failures (5xx and
 * connection errors) are retried with exponential backoff up to the call's attempt count.
 * Nothing it logs or returns holds a request header, a key or a URL query string.
 */
public final class VendorHttp {

    /** Waits between attempts; tests replace it so they do not sleep. */
    @FunctionalInterface
    public interface Sleeper {

        void sleep(Duration wait) throws InterruptedException;
    }

    private static final Logger LOG = LoggerFactory.getLogger(VendorHttp.class);

    private static final Duration BACKOFF_BASE = Duration.ofMillis(500);

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    private static final int EXCERPT_CHARS = 300;

    private static final int TOO_MANY_REQUESTS = 429;

    private static final int SERVER_ERROR = 500;

    private final HttpClient client;

    private final Set<String> schemes;

    private final Sleeper sleeper;

    /** Production: {@code https} only. */
    public VendorHttp() {
        this(Set.of("https"), Thread::sleep);
    }

    /**
     * For tests and wiring that must reach a local server: {@code allowedSchemes} replaces the {@code https}-only
     * rule, {@code sleeper} the backoff wait.
     */
    public VendorHttp(Set<String> allowedSchemes, Sleeper sleeper) {
        this.client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(CONNECT_TIMEOUT)
                .proxy(ProxySelector.getDefault())
                .build();
        this.schemes = Set.copyOf(allowedSchemes);
        this.sleeper = sleeper;
    }

    /** Sends {@code call}; a 2xx is {@code Ok}, anything else the mapped {@link VendorFailure}. */
    public VendorResult<VendorResponse> send(VendorCall call) {
        List<String> secrets = VendorRedaction.secretsOf(call.headers());
        Optional<VendorFailure> refusal = refuse(call);
        if (refusal.isPresent()) {
            return VendorResult.failed(refusal.get());
        }
        URI uri = URI.create(call.url());
        int attempts = Math.max(1, call.attempts());
        long end = System.nanoTime() + call.deadline().toNanos();
        VendorResult<VendorResponse> result = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            long remaining = end - System.nanoTime();
            if (remaining <= 0) {
                return VendorResult.failed(Reason.TIMEOUT, "no answer within " + call.deadline().toMillis() + " ms");
            }
            result = attemptOnce(call, uri, secrets, Duration.ofNanos(remaining));
            if (!(result instanceof VendorResult.Failed<VendorResponse> failed)) {
                return result;
            }
            VendorFailure failure = failed.failure();
            LOG.warn("vendor call failed: {} {}{} attempt {}/{} reason={} status={} code={}", call.method(),
                    uri.getHost(), safePath(uri, secrets), attempt, attempts, failure.reason(), failure.vendorStatus(),
                    failure.vendorCode());
            if (failure.reason() != Reason.VENDOR_UNAVAILABLE || attempt == attempts
                    || Thread.currentThread().isInterrupted()) {
                break;
            }
            try {
                sleeper.sleep(BACKOFF_BASE.multipliedBy(1L << (attempt - 1)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return result;
    }

    private Optional<VendorFailure> refuse(VendorCall call) {
        URI uri;
        try {
            uri = URI.create(call.url());
        } catch (IllegalArgumentException e) {
            return Optional.of(VendorFailure.of(Reason.VENDOR_REJECTED, "url is not valid"));
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!schemes.contains(scheme)) {
            return Optional.of(VendorFailure.of(Reason.VENDOR_REJECTED, "scheme not allowed: " + scheme));
        }
        String host = uri.getHost();
        if (host == null || uri.getUserInfo() != null) {
            return Optional.of(VendorFailure.of(Reason.VENDOR_REJECTED, "url has no usable host"));
        }
        if (!hostMatches(host, call.hosts())) {
            return Optional.of(VendorFailure.of(Reason.VENDOR_REJECTED, "host not declared by the provider: " + host));
        }
        return Optional.empty();
    }

    /** True when {@code host} is one of {@code patterns} (exact) or a subdomain of a {@code *.suffix} pattern. */
    static boolean hostMatches(String host, List<String> patterns) {
        String lowered = host.toLowerCase(Locale.ROOT);
        for (String pattern : patterns) {
            String wanted = pattern.toLowerCase(Locale.ROOT);
            if (wanted.startsWith("*.") ? lowered.endsWith(wanted.substring(1)) && lowered.length() > wanted.length() - 1
                    : lowered.equals(wanted)) {
                return true;
            }
        }
        return false;
    }

    private static String safePath(URI uri, List<String> secrets) {
        return VendorRedaction.excerpt(uri.getRawPath() == null ? "" : uri.getRawPath(), EXCERPT_CHARS, secrets);
    }

    private VendorResult<VendorResponse> attemptOnce(VendorCall call, URI uri, List<String> secrets, Duration budget) {
        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri);
            call.headers().forEach(builder::header);
            builder.method(call.method(), call.body().length == 0 && "GET".equals(call.method())
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofByteArray(call.body()));
            request = builder.build();
        } catch (IllegalArgumentException e) {
            return VendorResult.failed(Reason.VENDOR_REJECTED, "request is not valid");
        }
        CompletableFuture<HttpResponse<byte[]>> pending = client.sendAsync(request,
                info -> new CappedBody(call.maxBodyBytes(), info.headers().firstValueAsLong("content-length")));
        try {
            HttpResponse<byte[]> response = pending.get(budget.toNanos(), TimeUnit.NANOSECONDS);
            return interpret(call, response, secrets);
        } catch (TimeoutException e) {
            pending.cancel(true);
            return VendorResult.failed(Reason.TIMEOUT, "no answer within " + call.deadline().toMillis() + " ms");
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            return VendorResult.failed(Reason.VENDOR_UNAVAILABLE, "interrupted");
        } catch (ExecutionException e) {
            return transportFailure(call, e.getCause());
        }
    }

    private static VendorResult<VendorResponse> transportFailure(VendorCall call, Throwable cause) {
        for (Throwable t = cause; t != null; t = t.getCause()) {
            if (t instanceof BodyTooLarge) {
                return VendorResult.failed(Reason.VENDOR_REJECTED,
                        "response body exceeds the " + call.maxBodyBytes() + " byte cap");
            }
            if (t instanceof HttpConnectTimeoutException || t instanceof ConnectException) {
                return VendorResult.failed(Reason.VENDOR_UNAVAILABLE, "connection failed: " + t.getClass().getSimpleName());
            }
            if (t instanceof HttpTimeoutException) {
                return VendorResult.failed(Reason.TIMEOUT, "no answer within " + call.deadline().toMillis() + " ms");
            }
        }
        String type = cause == null ? "unknown" : cause.getClass().getSimpleName();
        return VendorResult.failed(cause instanceof IOException ? Reason.VENDOR_UNAVAILABLE : Reason.VENDOR_REJECTED,
                "transport failure: " + type);
    }

    private static VendorResult<VendorResponse> interpret(VendorCall call, HttpResponse<byte[]> response,
            List<String> secrets) {
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            return new VendorResult.Ok<>(new VendorResponse(status, response.headers().map(), response.body()));
        }
        byte[] body = response.body();
        String statusText = String.valueOf(status);
        if (status >= 300 && status < 400) {
            return VendorResult.failed(new VendorFailure(Reason.VENDOR_REJECTED, statusText, "",
                    "redirect refused (HTTP " + status + ")"));
        }
        Optional<Classified> classified = call.errorClassifier() == null
                ? Optional.empty()
                : call.errorClassifier().classify(status, body);
        Reason reason = classified.map(Classified::reason).orElseGet(() -> defaultReason(status));
        String code = classified.map(Classified::code).orElse("");
        String detail = "HTTP " + status + ": " + VendorRedaction.excerpt(body, EXCERPT_CHARS, secrets);
        return VendorResult.failed(new VendorFailure(reason, statusText, code, detail));
    }

    private static Reason defaultReason(int status) {
        if (status == 401 || status == 403) {
            return Reason.NOT_CONFIGURED;
        }
        if (status == TOO_MANY_REQUESTS) {
            return Reason.RATE_LIMITED;
        }
        return status >= SERVER_ERROR ? Reason.VENDOR_UNAVAILABLE : Reason.VENDOR_REJECTED;
    }

    private static final class BodyTooLarge extends IOException {

        BodyTooLarge(long cap) {
            super("body over " + cap + " bytes");
        }
    }

    /** Collects a body, cancelling the stream and failing as soon as it would pass {@code cap}. */
    private static final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {

        private final long cap;

        private final OptionalLong declared;

        private final CompletableFuture<byte[]> result = new CompletableFuture<>();

        private final ByteArrayOutputStream collected = new ByteArrayOutputStream();

        private Flow.Subscription subscription;

        private boolean done;

        CappedBody(long cap, OptionalLong declared) {
            this.cap = cap;
            this.declared = declared;
        }

        @Override
        public void onSubscribe(Flow.Subscription next) {
            subscription = next;
            if (declared.isPresent() && declared.getAsLong() > cap) {
                overflow();
                return;
            }
            next.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (done) {
                return;
            }
            for (ByteBuffer buffer : buffers) {
                if (collected.size() + (long) buffer.remaining() > cap) {
                    overflow();
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                collected.writeBytes(chunk);
            }
        }

        @Override
        public void onError(Throwable error) {
            done = true;
            result.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            if (!done) {
                done = true;
                result.complete(collected.toByteArray());
            }
        }

        @Override
        public CompletableFuture<byte[]> getBody() {
            return result;
        }

        private void overflow() {
            done = true;
            subscription.cancel();
            result.completeExceptionally(new BodyTooLarge(cap));
        }
    }
}
