package com.flowcortex.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** An admin finds and reads a member's conversation: the switch, the key, the reason and the audit row. */
@ChatIt
class AdminChatLogIT extends ChatItSupport {

    private static final String PATH = "/api/v1/admin/chat/conversations";
    private static final String REASON = "Yêu cầu hỗ trợ 1234: câu trả lời sai";

    @Autowired
    private ChatTestConfig.SwitchableLogSwitch logSwitch;

    @BeforeEach
    void switchOn() {
        logSwitch.on(true);
    }

    @AfterEach
    void switchOff() {
        logSwitch.on(false);
    }

    private ResponseEntity<Map> find(String token, String q) {
        return restTemplate.exchange(PATH + "?q={q}", HttpMethod.GET, new HttpEntity<>(bearer(token)), Map.class, q);
    }

    private <T> ResponseEntity<T> read(String token, UUID id, String reason, Class<T> type) {
        return restTemplate.exchange(PATH + "/{id}/log?reason={reason}", HttpMethod.GET,
                new HttpEntity<>(bearer(token)), type, id, reason);
    }

    private List<Map<String, Object>> auditOf(UUID conversation) {
        return jdbcTemplate.queryForList("SELECT actor_user_id, action, status, "
                + "change_summary ->> 'memberId' AS member, change_summary ->> 'reason' AS reason "
                + "FROM admin_audit_event WHERE resource_type = 'chat_conversation' AND resource_id = ?",
                conversation.toString());
    }

    @Test
    void aReadIsAuditedAndReplacedMessagesAndRatingsAreLabelled() {
        UserView owner = member("log-owner");
        UUID conversation = conversation(owner.id(), "Private title");
        UUID replaced = seedMessage(conversation, 1, "user", "first try", "done");
        jdbcTemplate.update("UPDATE chat_message SET superseded_at = now() WHERE id = ?", replaced);
        seedMessage(conversation, 2, "user", "second try", "done");
        UUID answer = seedMessage(conversation, 3, "assistant", "an answer", "done");
        jdbcTemplate.update("INSERT INTO chat_message_feedback (message_id, member_id, verdict, reason) "
                + "VALUES (?, ?, 'down', 'sai giá')", answer, owner.id());

        ResponseEntity<Map> response = read(login(admin.email()), conversation, REASON, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getBody()).containsEntry("title", "Private title");
        List<Map<String, Object>> messages = (List<Map<String, Object>>) response.getBody().get("messages");
        assertThat(messages).extracting(message -> message.get("body"))
                .containsExactly("first try", "second try", "an answer");
        assertThat(messages).extracting(message -> message.get("superseded")).containsExactly(true, false, false);
        assertThat((Map<String, Object>) messages.getLast().get("feedback")).containsEntry("verdict", "down")
                .containsEntry("reason", "sai giá");
        assertThat(auditOf(conversation)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("actor_user_id", admin.id()).containsEntry("action", "chat_conversation.read")
                .containsEntry("status", "success").containsEntry("member", owner.id().toString())
                .containsEntry("reason", REASON));
    }

    @Test
    void anAuditRowThatCannotBeWrittenRefusesTheRead() {
        UUID conversation = conversation(member("log-no-audit").id(), "Private title");
        seedMessage(conversation, 1, "user", "secret words", "done");
        String token = login(admin.email());
        jdbcTemplate.execute("ALTER TABLE admin_audit_event RENAME TO admin_audit_event_away");
        ResponseEntity<String> refused;
        try {
            refused = read(token, conversation, REASON, String.class);
        } finally {
            jdbcTemplate.execute("ALTER TABLE admin_audit_event_away RENAME TO admin_audit_event");
        }

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(refused.getBody()).doesNotContain("secret words", "Private title");
    }

    @Test
    void aConversationIsFoundByEmailMemberIdOrItsOwnIdButNeverByItsWords() {
        UserView owner = member("log-find");
        UUID first = conversation(owner.id(), "Zebra title");
        UUID second = conversation(owner.id(), "Other");
        seedMessage(first, 1, "user", "giraffe", "done");
        String token = login(admin.email());

        assertThat(find(token, owner.email().toUpperCase()).getBody()).containsEntry("total", 2);
        assertThat(find(token, owner.id().toString()).getBody()).containsEntry("total", 2);
        ResponseEntity<Map> byId = find(token, second.toString());
        assertThat(byId.getBody()).containsEntry("total", 1);
        assertThat((List<Map<String, Object>>) byId.getBody().get("items")).singleElement().satisfies(row -> assertThat(
                row).containsEntry("id", second.toString()).containsEntry("memberEmail", owner.email())
                        .doesNotContainKey("title"));
        for (String words : List.of("Zebra title", "giraffe", "log-find")) {
            assertThat(find(token, words).getBody()).as(words).containsEntry("total", 0);
        }
        assertThat(auditOf(first)).isEmpty();
    }

    @Test
    void theSwitchIsOffByDefaultAndThenNothingIsReadOrRecorded() {
        logSwitch.on(false);
        UUID conversation = conversation(member("log-off").id(), "Thread");
        String token = login(admin.email());

        ResponseEntity<Problem> refused = read(token, conversation, REASON, Problem.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(refused.getBody().code()).isEqualTo("chat-log-disabled");
        assertThat(find(token, conversation.toString()).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(auditOf(conversation)).isEmpty();
    }

    @Test
    void aShortReasonAndAnUnknownConversationAreRefusedUnrecorded() {
        UUID conversation = conversation(member("log-refused").id(), "Thread");
        String token = login(admin.email());
        UUID unknown = UUID.randomUUID();

        ResponseEntity<Problem> tooShort = read(token, conversation, "why", Problem.class);
        ResponseEntity<Problem> missing = read(token, unknown, REASON, Problem.class);

        assertThat(tooShort.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(tooShort.getBody().errors()).containsKey("reason");
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(auditOf(conversation)).isEmpty();
        assertThat(auditOf(unknown)).isEmpty();
    }

    @Test
    void theOwnerAStaffRoleWithoutTheKeyAndAGuestMayNotSearchOrRead() {
        UserView owner = member("log-self");
        UUID conversation = conversation(owner.id(), "Thread");
        String manager = login(userService.createUser(admin.id(), uniqueEmail("log-manager"), "password123", "Staff",
                "OPERATION_MANAGER").email());

        for (String token : List.of(login(owner.email()), manager)) {
            assertThat(read(token, conversation, REASON, String.class).getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(find(token, conversation.toString()).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
        assertThat(restTemplate.getForEntity(PATH + "?q=x", String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(auditOf(conversation)).isEmpty();
    }
}
