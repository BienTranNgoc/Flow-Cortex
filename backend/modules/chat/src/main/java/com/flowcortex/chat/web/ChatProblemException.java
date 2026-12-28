package com.flowcortex.chat.web;

import com.flowcortex.shared.web.LocalizedMessage;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * A chat refusal rendered as RFC 9457 problem {@code https://flow-cortex.dev/problems/<code>}, with
 * optional extra members and field {@code errors}. The detail and every field error are message
 * bundle keys, put into the request's language by {@link ChatProblemHandler}.
 */
public class ChatProblemException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final LocalizedMessage detail;
    private final Map<String, Object> properties = new LinkedHashMap<>();
    private final Map<String, LocalizedMessage> fieldErrors = new LinkedHashMap<>();

    public ChatProblemException(HttpStatus status, String code, LocalizedMessage detail) {
        super(detail.toString());
        this.status = status;
        this.code = code;
        this.detail = detail;
    }

    public static ChatProblemException conversationNotFound() {
        return new ChatProblemException(HttpStatus.NOT_FOUND, "chat-conversation-not-found",
                new LocalizedMessage("chat.conversation.notFound"));
    }

    /** 404 {@code chat-memory-fact-not-found}: the fact is missing or belongs to another member, the same either way. */
    public static ChatProblemException memoryFactNotFound() {
        return new ChatProblemException(HttpStatus.NOT_FOUND, "chat-memory-fact-not-found",
                new LocalizedMessage("chat.memory.factNotFound"));
    }

    /** 404 {@code chat-memory-version-not-found}: the fact or its version is missing, or is another member's. */
    public static ChatProblemException memoryVersionNotFound() {
        return new ChatProblemException(HttpStatus.NOT_FOUND, "chat-memory-version-not-found",
                new LocalizedMessage("chat.memory.versionNotFound"));
    }

    public static ChatProblemException folderNotFound() {
        return new ChatProblemException(HttpStatus.NOT_FOUND, "chat-folder-not-found",
                new LocalizedMessage("chat.folder.notFound"));
    }

    /** 409 {@code chat-folder-limit}: the member already holds {@code max} folders. */
    public static ChatProblemException folderLimit(int max) {
        return new ChatProblemException(HttpStatus.CONFLICT, "chat-folder-limit",
                new LocalizedMessage("chat.folder.limit", max));
    }

    /** 400 {@code validation-failed}; {@code errors} maps each refused field to its message. */
    public static ChatProblemException validationFailed(Map<String, LocalizedMessage> errors) {
        return new ChatProblemException(HttpStatus.BAD_REQUEST, "validation-failed",
                new LocalizedMessage("problem.validationFailed")).withFieldErrors(errors);
    }

    public static ChatProblemException messageNotFound() {
        return new ChatProblemException(HttpStatus.NOT_FOUND, "chat-message-not-found",
                new LocalizedMessage("chat.message.notFound"));
    }

    /** 409 {@code chat-message-not-rateable}: not an assistant answer, not finished, or replaced by an edit. */
    public static ChatProblemException messageNotRateable() {
        return new ChatProblemException(HttpStatus.CONFLICT, "chat-message-not-rateable",
                new LocalizedMessage("chat.message.notRateable"));
    }

    /** 409 {@code chat-message-not-editable}: not a member message, or already replaced by an edit. */
    public static ChatProblemException messageNotEditable() {
        return new ChatProblemException(HttpStatus.CONFLICT, "chat-message-not-editable",
                new LocalizedMessage("chat.message.notEditable"));
    }

    public static ChatProblemException disabled() {
        return new ChatProblemException(HttpStatus.SERVICE_UNAVAILABLE, "chat-disabled",
                new LocalizedMessage("chat.disabled"));
    }

    /** 503 {@code chat-log-disabled}: the server does not let admins read member conversations. */
    public static ChatProblemException logDisabled() {
        return new ChatProblemException(HttpStatus.SERVICE_UNAVAILABLE, "chat-log-disabled",
                new LocalizedMessage("chat.log.disabled"));
    }

    /** 404 {@code chat-log-read-ended}: no open read by this admin; reading on needs a new reason. */
    public static ChatProblemException logReadEnded() {
        return new ChatProblemException(HttpStatus.NOT_FOUND, "chat-log-read-ended",
                new LocalizedMessage("chat.log.readEnded"));
    }

    public static ChatProblemException turnInProgress() {
        return new ChatProblemException(HttpStatus.CONFLICT, "chat-turn-in-progress",
                new LocalizedMessage("chat.turn.inProgress"));
    }

    public static ChatProblemException turnNotRetryable() {
        return new ChatProblemException(HttpStatus.CONFLICT, "chat-turn-not-retryable",
                new LocalizedMessage("chat.turn.notRetryable"));
    }

    public static ChatProblemException idempotencyKeyReused() {
        return new ChatProblemException(HttpStatus.UNPROCESSABLE_CONTENT, "idempotency-key-reused",
                new LocalizedMessage("chat.idempotency.reused"));
    }

    /** 400 {@code chat-card-invalid}; {@code errors} maps each refused card field to its message. */
    public static ChatProblemException cardInvalid(Map<String, LocalizedMessage> errors) {
        return new ChatProblemException(HttpStatus.BAD_REQUEST, "chat-card-invalid",
                new LocalizedMessage("chat.card.invalid")).withFieldErrors(errors);
    }

    /** 409 {@code chat-card-changed}: the script card was saved, replaced or set aside since the client read it. */
    public static ChatProblemException cardChanged() {
        return new ChatProblemException(HttpStatus.CONFLICT, "chat-card-changed",
                new LocalizedMessage("chat.card.changed"));
    }

    /** 409 {@code chat-card-images-expired}: an image of the card is gone, so the member attaches new ones. */
    public static ChatProblemException cardImagesExpired() {
        return new ChatProblemException(HttpStatus.CONFLICT, "chat-card-images-expired",
                new LocalizedMessage("chat.card.imagesExpired"));
    }

    /** 409 {@code chat-card-expired}: the card was proposed too long ago to confirm; the member asks again. */
    public static ChatProblemException cardExpired() {
        return new ChatProblemException(HttpStatus.CONFLICT, "chat-card-expired",
                new LocalizedMessage("chat.card.expired"));
    }

    /**
     * 409 {@code chat-card-estimate-changed}: the run costs something else than the card said; {@code estimate}
     * is the price now ({@code totalCredits} and {@code steps}), and no run was started.
     */
    public static ChatProblemException cardEstimateChanged(Map<String, Object> estimate) {
        return new ChatProblemException(HttpStatus.CONFLICT, "chat-card-estimate-changed",
                new LocalizedMessage("chat.card.estimateChanged")).with("estimate", estimate);
    }

    /** 429 {@code chat-quota} for a day limit; {@code resumeAt} is the next 00:00 Asia/Ho_Chi_Minh. */
    public static ChatProblemException quotaExhausted(Instant resumeAt) {
        return new ChatProblemException(HttpStatus.TOO_MANY_REQUESTS, "chat-quota",
                new LocalizedMessage("chat.quota.exhausted")).with("resumeAt", resumeAt);
    }

    /** 429 {@code chat-quota} for the per-minute limit; {@code resumeAt} is when the next send is allowed. */
    public static ChatProblemException rateLimited(Instant resumeAt) {
        return new ChatProblemException(HttpStatus.TOO_MANY_REQUESTS, "chat-quota",
                new LocalizedMessage("chat.quota.perMinute")).with("resumeAt", resumeAt);
    }

    public ChatProblemException with(String name, Object value) {
        properties.put(name, value);
        return this;
    }

    public ChatProblemException withFieldErrors(Map<String, LocalizedMessage> errors) {
        fieldErrors.putAll(errors);
        return this;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public LocalizedMessage detail() {
        return detail;
    }

    public Map<String, Object> properties() {
        return Collections.unmodifiableMap(properties);
    }

    public Map<String, LocalizedMessage> fieldErrors() {
        return Collections.unmodifiableMap(fieldErrors);
    }
}
