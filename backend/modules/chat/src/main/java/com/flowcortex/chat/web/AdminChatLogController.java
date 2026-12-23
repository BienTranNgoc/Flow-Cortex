package com.flowcortex.chat.web;

import com.flowcortex.chat.config.ChatLogSwitch;
import com.flowcortex.chat.conversation.ConversationLog;
import com.flowcortex.chat.conversation.ConversationLog.LoggedConversation;
import com.flowcortex.chat.conversation.ConversationLog.LoggedMessage;
import com.flowcortex.chat.web.ConversationController.FeedbackView;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequirePermission;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.shared.web.audit.AdminAudit;
import com.flowcortex.user.api.AdminReadAudit;
import com.flowcortex.user.api.UserDirectory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code /api/v1/admin/chat/conversations} — finds a member's conversations and reads one of them, a page at a time.
 * Every route needs {@code chat.conversation.view}, which no role is granted by default, and answers 503 while the
 * server switch is off. The search takes ids or an exact email only and returns nothing the member wrote.
 */
@RestController
@RequestMapping("/api/v1/admin/chat/conversations")
class AdminChatLogController {

    static final String READ_ACTION = "chat_conversation.read";
    static final int MIN_REASON = 10;
    static final int MAX_REASON = 500;
    /** Messages of one page of a conversation. */
    static final int LOG_PAGE_SIZE = 50;
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGE = Integer.MAX_VALUE / MAX_PAGE_SIZE;
    private static final Pattern UUID_TEXT = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private final ChatLogSwitch logSwitch;
    private final ConversationLog log;
    private final AdminReadAudit audit;
    private final UserDirectory users;
    private final MemberEmails emails;
    private final JsonMapper jsonMapper;

    AdminChatLogController(ChatLogSwitch logSwitch, ConversationLog log, AdminReadAudit audit, UserDirectory users,
            MemberEmails emails, JsonMapper jsonMapper) {
        this.emails = emails;
        this.logSwitch = logSwitch;
        this.log = log;
        this.audit = audit;
        this.users = users;
        this.jsonMapper = jsonMapper;
    }

    /** {@code memberEmail} is null once the account is gone, and masked for a reader without the identity key. */
    @Schema(name = "AdminChatConversation")
    record ConversationRow(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID memberId,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String memberEmail,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant lastActivityAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) int messages) {
    }

    /** {@code superseded} marks a message the member's edit replaced: the member no longer sees it. */
    @Schema(name = "AdminChatLogMessage")
    record LogMessage(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String role,
            @Schema(requiredMode = RequiredMode.REQUIRED) String kind,
            @Schema(requiredMode = RequiredMode.REQUIRED) String status,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String body,
            @Schema(implementation = Object.class, types = {"object", "null"}, requiredMode = RequiredMode.REQUIRED)
            JsonNode payload,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean superseded,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"object", "null"}) FeedbackView feedback) {
    }

    /** {@code readId} is the recorded read the later pages load under; {@code nextAfter} is null on the last page. */
    @Schema(name = "AdminChatLog")
    record LogView(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID readId,
            @Schema(requiredMode = RequiredMode.REQUIRED) ConversationRow conversation,
            @Schema(requiredMode = RequiredMode.REQUIRED) String title,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<LogMessage> messages,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Integer nextAfter) {
    }

    @Schema(name = "AdminChatLogPage")
    record LogPageView(
            @Schema(requiredMode = RequiredMode.REQUIRED) List<LogMessage> messages,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Integer nextAfter) {
    }

    @Schema(name = "AdminChatConversationSearch")
    record SearchRequest(@NotBlank @Size(max = 255) String q, @Min(0) @Max(MAX_PAGE) Integer page,
            @Min(1) @Max(MAX_PAGE_SIZE) Integer size) {
    }

    @Schema(name = "AdminChatLogRead")
    record ReadRequest(@Schema(requiredMode = RequiredMode.REQUIRED, minLength = MIN_REASON, maxLength = MAX_REASON)
            String reason) {
    }

    /** The email sought is a request body, never part of the address, which access logs keep. */
    @Operation(operationId = "searchAdminChatConversations")
    @RequirePermission(Permission.CHAT_CONVERSATION_VIEW)
    @AdminAudit("chat_conversation.search")
    @ResponseStatus(HttpStatus.OK)
    @PostMapping(value = "/search", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    PageView<ConversationRow> find(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SearchRequest request) {
        requireEnabled();
        int page = request.page() == null ? 0 : request.page();
        int size = request.size() == null ? DEFAULT_PAGE_SIZE : request.size();
        String term = request.q().strip();
        Optional<UUID> id = UUID_TEXT.matcher(term).matches() ? Optional.of(UUID.fromString(term))
                : users.findIdByEmail(term);
        if (id.isEmpty()) {
            return new PageView<>(List.of(), page, size, 0);
        }
        List<LoggedConversation> found = log.find(id.get(), size, (long) page * size);
        Map<UUID, String> shown = emails.shownTo(UUID.fromString(jwt.getSubject()),
                found.stream().map(LoggedConversation::ownerId).distinct().toList());
        return new PageView<>(found.stream().map(row -> row(row, shown)).toList(), page, size, log.count(id.get()));
    }

    /** The audit row is written before any message is loaded; when it cannot be written nothing is returned. */
    @Operation(operationId = "readAdminChatConversation")
    @RequirePermission(Permission.CHAT_CONVERSATION_VIEW)
    @AdminAudit(value = READ_ACTION, recordedByHandler = true)
    @ResponseStatus(HttpStatus.OK)
    @PostMapping(value = "/{id}/log", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<LogView> read(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestBody ReadRequest body, HttpServletRequest request) {
        requireEnabled();
        String why = body.reason() == null ? "" : body.reason().strip();
        if (why.length() < MIN_REASON || why.length() > MAX_REASON) {
            throw ChatProblemException.validationFailed(
                    Map.of("reason", new LocalizedMessage("chat.log.reason.invalid", MIN_REASON, MAX_REASON)));
        }
        LoggedConversation conversation = log.conversation(id)
                .orElseThrow(ChatProblemException::conversationNotFound);
        UUID reader = UUID.fromString(jwt.getSubject());
        audit.recordOrRefuse(reader, READ_ACTION, "chat_conversation", id.toString(), null,
                jsonMapper.createObjectNode().put("memberId", conversation.ownerId().toString()).put("reason", why),
                request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT));
        ConversationLog.OpenRead opened = log.open(reader, id).orElseThrow(ChatProblemException::conversationNotFound);
        ConversationLog.Page first = log.page(opened.id(), reader, id, 0, LOG_PAGE_SIZE)
                .orElseThrow(ChatProblemException::logReadEnded);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new LogView(opened.id(),
                row(conversation, emails.shownTo(reader, List.of(conversation.ownerId()))), opened.title(),
                first.messages().stream().map(this::message).toList(), first.nextAfter()));
    }

    /** The messages after {@code after}, under a read this admin recorded within the last hour; it writes no new row. */
    @Operation(operationId = "readAdminChatConversationPage")
    @RequirePermission(Permission.CHAT_CONVERSATION_VIEW)
    @GetMapping(value = "/{id}/log/{readId}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<LogPageView> readOn(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @PathVariable UUID readId, @RequestParam @Min(0) int after) {
        requireEnabled();
        ConversationLog.Page next = log.page(readId, UUID.fromString(jwt.getSubject()), id, after, LOG_PAGE_SIZE)
                .orElseThrow(ChatProblemException::logReadEnded);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new LogPageView(next.messages().stream().map(this::message).toList(), next.nextAfter()));
    }

    private void requireEnabled() {
        if (!logSwitch.enabled()) {
            throw ChatProblemException.logDisabled();
        }
    }

    private static ConversationRow row(LoggedConversation row, Map<UUID, String> emails) {
        return new ConversationRow(row.id(), row.ownerId(), emails.get(row.ownerId()), row.createdAt(),
                row.lastActivityAt(), row.messages());
    }

    private LogMessage message(LoggedMessage message) {
        return new LogMessage(message.id(), message.role(), message.kind(), message.status(), message.body(),
                message.payload() == null ? null : jsonMapper.readTree(message.payload()), message.createdAt(),
                message.superseded(), message.feedback() == null ? null
                        : new FeedbackView(message.feedback().verdict(), message.feedback().reason()));
    }
}
