package com.flowcortex.shared.security.authz;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The closed catalog of admin permission keys, {@code <module>.<feature>.<action>}. A route posture
 * names constants of this enum, so a key that does not exist fails compilation. Declaration order is
 * the display order and mirrors {@code permission.sort_order} in the database.
 */
public enum Permission {
    USER_ACCOUNT_VIEW("user.account.view", false),
    USER_ACCOUNT_CREATE("user.account.create", false),
    USER_ACCOUNT_UPDATE("user.account.update", false),
    USER_ACCOUNT_CHANGE_ROLE("user.account.change_role", false),
    USER_ACCOUNT_SUSPEND("user.account.suspend", false),
    USER_ACCOUNT_DELETE("user.account.delete", false),
    WORKFLOW_RUN_VIEW("workflow.run.view", false),
    WORKFLOW_WORKFLOW_MANAGE("workflow.workflow.manage", false),
    SUPPORT_TICKET_VIEW("support.ticket.view", false),
    SUPPORT_TICKET_REPLY("support.ticket.reply", false),
    SUPPORT_TICKET_CLOSE("support.ticket.close", false),
    SUPPORT_TICKET_ASSIGN("support.ticket.assign", false),
    CONTENT_HELP_TOPIC_VIEW("content.help_topic.view", false),
    CONTENT_HELP_TOPIC_MANAGE("content.help_topic.manage", false),
    CONTENT_HELP_ARTICLE_VIEW("content.help_article.view", false),
    CONTENT_HELP_ARTICLE_MANAGE("content.help_article.manage", false),
    CONTENT_DOCUMENT_VIEW("content.document.view", false),
    CONTENT_DOCUMENT_MANAGE("content.document.manage", false),
    CONTENT_MEDIA_VIEW("content.media.view", false),
    CONTENT_MEDIA_MANAGE("content.media.manage", false),
    PLATFORM_SETTING_VIEW("platform.setting.view", false),
    PLATFORM_SETTING_UPDATE("platform.setting.update", false),
    PLATFORM_SMS_OUTBOX_VIEW("platform.sms_outbox.view", false),
    SYSTEM_ROLE_VIEW("system.role.view", true),
    SYSTEM_ROLE_MANAGE("system.role.manage", true),
    SYSTEM_ADMIN_ACCOUNT_VIEW("system.admin_account.view", true),
    SYSTEM_ADMIN_ACCOUNT_MANAGE("system.admin_account.manage", true),
    AI_PROVIDER_VIEW("ai.provider.view", false),
    AI_PROVIDER_UPDATE("ai.provider.update", false),
    WORKFLOW_RUN_EXPORT("workflow.run.export", false),
    WORKFLOW_RUN_CANCEL("workflow.run.cancel", false),
    WORKFLOW_WORKFLOW_VIEW("workflow.workflow.view", false),
    WORKFLOW_WORKFLOW_EXPORT("workflow.workflow.export", false),
    PAYMENT_SETTING_VIEW("payment.setting.view", false),
    PAYMENT_SETTING_UPDATE("payment.setting.update", false),
    USER_ACCOUNT_EXPORT("user.account.export", false),
    CONTENT_TREND_TEMPLATE_VIEW("content.trend_template.view", false),
    CONTENT_TREND_TEMPLATE_MANAGE("content.trend_template.manage", false),
    AI_MODEL_VIEW("ai.model.view", false),
    AI_MODEL_UPDATE("ai.model.update", false),
    SYSTEM_AUDIT_LOG_VIEW("system.audit_log.view", false),
    SYSTEM_AUDIT_LOG_EXPORT("system.audit_log.export", false),
    USER_ACCOUNT_VIEW_PII("user.account.view_pii", false),
    MODERATION_REPORT_VIEW("moderation.report.view", false),
    MODERATION_REPORT_RESOLVE("moderation.report.resolve", false),
    MODERATION_CONTENT_HIDE("moderation.content.hide", false),
    CHAT_CONVERSATION_VIEW("chat.conversation.view", false),
    USER_ACCOUNT_ADJUST_CREDIT("user.account.adjust_credit", false),
    PAYMENT_REVIEW_VIEW("payment.review.view", false),
    CONTENT_FILM_SAMPLE_MANAGE("content.film_sample.manage", false),
    CONTENT_FILM_CONFIRMATION_VIEW("content.film_confirmation.view", false);

    private static final Map<String, Permission> BY_KEY =
            Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(Permission::key, Function.identity()));

    private final String key;
    private final String module;
    private final String feature;
    private final String action;
    private final boolean superAdminOnly;

    Permission(String key, boolean superAdminOnly) {
        String[] parts = key.split("\\.", 3);
        this.key = key;
        this.module = parts[0];
        this.feature = parts[1];
        this.action = parts[2];
        this.superAdminOnly = superAdminOnly;
    }

    @JsonValue
    public String key() {
        return key;
    }

    public String module() {
        return module;
    }

    public String feature() {
        return feature;
    }

    public String action() {
        return action;
    }

    /** True when only the super admin may hold the key; no other role is ever granted it. */
    public boolean superAdminOnly() {
        return superAdminOnly;
    }

    public static Optional<Permission> fromKey(String key) {
        return Optional.ofNullable(key == null ? null : BY_KEY.get(key));
    }
}
