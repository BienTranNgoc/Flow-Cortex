package com.flowcortex.llm.vendor;

import com.flowcortex.llm.vendor.VendorFailure.Reason;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One request for {@link VendorHttp}. {@code hosts} are the host patterns the calling provider declares
 * (an exact host, or {@code *.suffix} for any subdomain); a URL that is not {@code https} on one of them is
 * refused before any request is made. {@code deadline} bounds the whole call: every attempt, its backoff and
 * body read. {@code attempts} is the most tries a transient failure (5xx, connection error) gets: 3 by default, 1 opts out of any retry.
 */
public record VendorCall(
        String method,
        String url,
        Map<String, String> headers,
        byte[] body,
        Duration deadline,
        long maxBodyBytes,
        int attempts,
        List<String> hosts,
        ErrorClassifier errorClassifier) {

    public static final int DEFAULT_ATTEMPTS = 3;

    /** The member image upload cap; also the default cap for any body read. */
    public static final long IMAGE_BODY_CAP = 10L * 1024 * 1024;

    /** A vendor's own reading of a non-2xx answer; empty leaves the status to the default mapping. */
    @FunctionalInterface
    public interface ErrorClassifier {

        Optional<Classified> classify(int status, byte[] body);
    }

    /** The reason and vendor code a classifier chose; {@code code} may be empty. */
    public record Classified(Reason reason, String code) {
    }

    public VendorCall {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(deadline, "deadline");
        headers = Map.copyOf(headers);
        hosts = List.copyOf(hosts);
        body = body == null ? new byte[0] : body;
    }

    public static VendorCall get(String url, List<String> hosts, Duration deadline) {
        return new VendorCall("GET", url, Map.of(), null, deadline, IMAGE_BODY_CAP, DEFAULT_ATTEMPTS, hosts, null);
    }

    public static VendorCall post(String url, List<String> hosts, Duration deadline, String contentType, byte[] body) {
        return new VendorCall("POST", url, Map.of("Content-Type", contentType), body, deadline, IMAGE_BODY_CAP,
                DEFAULT_ATTEMPTS, hosts, null);
    }

    public VendorCall header(String name, String value) {
        Map<String, String> next = new LinkedHashMap<>(headers);
        next.put(name, value);
        return new VendorCall(method, url, next, body, deadline, maxBodyBytes, attempts, hosts, errorClassifier);
    }

    public VendorCall attempts(int count) {
        return new VendorCall(method, url, headers, body, deadline, maxBodyBytes, count, hosts, errorClassifier);
    }

    public VendorCall maxBodyBytes(long cap) {
        return new VendorCall(method, url, headers, body, deadline, cap, attempts, hosts, errorClassifier);
    }

    public VendorCall errorClassifier(ErrorClassifier classifier) {
        return new VendorCall(method, url, headers, body, deadline, maxBodyBytes, attempts, hosts, classifier);
    }
}
