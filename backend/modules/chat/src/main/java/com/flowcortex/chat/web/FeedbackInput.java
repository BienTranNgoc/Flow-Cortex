package com.flowcortex.chat.web;

import com.flowcortex.shared.web.LocalizedMessage;
import java.util.LinkedHashMap;
import java.util.Map;

/** A rating that passed the request rules: {@code up} or {@code down}, its reason trimmed or null. */
record FeedbackInput(String verdict, String reason) {

    static final int MAX_REASON_CHARS = 500;

    static FeedbackInput of(String verdict, String reason) {
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        if (!"up".equals(verdict) && !"down".equals(verdict)) {
            errors.put("verdict", new LocalizedMessage("chat.feedback.verdict.invalid"));
        }
        String trimmed = reason == null ? "" : reason.strip();
        if (trimmed.codePointCount(0, trimmed.length()) > MAX_REASON_CHARS) {
            errors.put("reason", new LocalizedMessage("chat.feedback.reason.tooLong", MAX_REASON_CHARS));
        }
        if (!errors.isEmpty()) {
            throw ChatProblemException.validationFailed(errors);
        }
        return new FeedbackInput(verdict, trimmed.isEmpty() ? null : trimmed);
    }
}
