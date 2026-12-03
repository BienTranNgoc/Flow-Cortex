package com.flowcortex.llm.vendor;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Makes vendor text safe to put in a failure detail or a log line: query strings are cut from every URL,
 * every secret is masked, control characters are collapsed and the length is bounded.
 */
public final class VendorRedaction {

    static final String MASK = "[redacted]";

    private static final Pattern URL_QUERY = Pattern.compile("(?i)(https?://[^\\s\"'?#]*)[?#][^\\s\"']*");

    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}+");

    private static final Set<String> PLAIN_HEADERS = Set.of("content-type", "accept", "content-length", "user-agent");

    private static final int MIN_TOKEN = 6;

    private VendorRedaction() {
    }

    /**
     * What to mask for a call carrying these request headers: every header except the plain ones, as a whole
     * value and, for a {@code Key abc}-style value, each word of it.
     */
    public static List<String> secretsOf(Map<String, String> headers) {
        List<String> secrets = new ArrayList<>();
        headers.forEach((name, value) -> {
            if (value == null || value.isBlank() || PLAIN_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                return;
            }
            secrets.add(value);
            for (String word : value.split("\\s+")) {
                if (word.length() >= MIN_TOKEN) {
                    secrets.add(word);
                }
            }
        });
        return secrets;
    }

    public static String excerpt(byte[] body, int maxChars, Collection<String> secrets) {
        return excerpt(new String(body, StandardCharsets.UTF_8), maxChars, secrets);
    }

    /** {@code text} with its URL query strings cut, {@code secrets} masked and at most {@code maxChars} long. */
    public static String excerpt(String text, int maxChars, Collection<String> secrets) {
        String safe = text == null ? "" : text;
        safe = URL_QUERY.matcher(safe).replaceAll("$1");
        for (String secret : secrets) {
            if (secret != null && !secret.isBlank()) {
                safe = safe.replace(secret, MASK);
            }
        }
        safe = CONTROL.matcher(safe).replaceAll(" ").strip();
        return safe.length() <= maxChars ? safe : safe.substring(0, maxChars) + "...";
    }
}
