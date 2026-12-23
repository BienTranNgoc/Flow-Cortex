package com.flowcortex.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.user.pii.PiiMask;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** The chat usage report over HTTP. Its rows lie in a year no other test writes to, as the table is shared. */
@ChatIt
class AdminChatUsageIT extends ChatItSupport {

    private static final String PATH = "/api/v1/admin/chat/usage";
    private static final String RANGE = "?from=2031-03-01&to=2031-03-02";
    private static final String FLASH = "gemini-3.8-flash";
    private static final String UNPRICED = "gemini-3.5-flash";

    private void turn(UUID member, String model, String state, Integer in, Integer out, String cost, String at) {
        jdbcTemplate.update("INSERT INTO chat_turn_usage (turn_id, member_id, conversation_id, model_key, outcome, "
                        + "usage_state, input_tokens, output_tokens, cost_credits, created_at) "
                        + "VALUES (?, ?, ?, ?, 'done', ?, ?, ?, ?, ?)",
                UUID.randomUUID(), member, UUID.randomUUID(), model, state, in, out,
                cost == null ? null : new BigDecimal(cost), Timestamp.from(Instant.parse(at)));
    }

    /** Vietnam days: the first two rows fall on 1 March, the next three on 2 March, the last outside the range. */
    private void seed(UUID heavy, UUID light) {
        jdbcTemplate.update("DELETE FROM chat_turn_usage WHERE created_at >= '2031-01-01'");
        turn(heavy, FLASH, "known", 1000, 100, "2.8", "2031-02-28T17:00:00Z");
        turn(heavy, FLASH, "partial", 10, 1, "0.028", "2031-03-01T16:59:59Z");
        turn(light, UNPRICED, "known", 12, 7, null, "2031-03-01T17:00:00Z");
        turn(light, null, "unknown", null, null, null, "2031-03-02T10:00:00Z");
        turn(heavy, FLASH, "unknown", null, null, null, "2031-03-02T11:00:00Z");
        turn(heavy, FLASH, "known", 5, 5, "9", "2031-03-02T17:00:00Z");
    }

    private <T> ResponseEntity<T> get(String token, String path, Class<T> type) {
        return restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(bearer(token)), type);
    }

    @Test
    void turnsAreCountedByDayModelAndMemberWithTheUncountedAndUnpricedOnesApart() {
        UserView heavy = member("usage-heavy");
        UUID gone = UUID.randomUUID();
        seed(heavy.id(), gone);
        String token = login(admin.email());

        Map<String, Object> report = get(token, PATH + RANGE, Map.class).getBody();
        Map<String, Object> members = get(token, PATH + "/members" + RANGE + "&size=1&page=1", Map.class).getBody();

        assertThat((Map<String, Object>) report.get("total")).containsEntry("turns", 5)
                .containsEntry("partialTurns", 1).containsEntry("unknownTurns", 2).containsEntry("unpricedTurns", 1)
                .containsEntry("inputTokens", 1022).containsEntry("outputTokens", 108)
                .containsEntry("costCredits", 2.828);
        List<Map<String, Object>> days = (List<Map<String, Object>>) report.get("days");
        assertThat(days).extracting(day -> day.get("day")).containsExactly("2031-03-02", "2031-03-01");
        assertThat((Map<String, Object>) days.getFirst().get("usage")).containsEntry("turns", 3)
                .containsEntry("costCredits", null);
        List<Map<String, Object>> models = (List<Map<String, Object>>) report.get("models");
        assertThat(models).extracting(model -> model.get("modelKey")).containsExactly(FLASH, UNPRICED, null);
        assertThat((Map<String, Object>) models.getLast().get("usage")).containsEntry("inputTokens", null)
                .containsEntry("unknownTurns", 1);
        assertThat(members).containsEntry("total", 2);
        assertThat((List<Map<String, Object>>) members.get("items")).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("memberId", gone.toString()).containsEntry("email", null));
    }

    @Test
    void theMemberTableIsExportedAsCsv() {
        UserView heavy = member("usage-export");
        seed(heavy.id(), UUID.randomUUID());

        ResponseEntity<String> file = get(login(admin.email()), PATH + "/export" + RANGE + "&by=member",
                String.class);

        assertThat(file.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(file.getHeaders().getContentType().toString()).startsWith("text/csv");
        assertThat(file.getHeaders().getFirst("X-Total-Count")).isEqualTo("2");
        assertThat(file.getBody()).contains("\"" + heavy.email() + "\",\"3\",\"1\",\"1\",\"0\",\"1010\",\"101\"");
    }

    private List<Map<String, Object>> exportsBy(UserView actor) {
        return jdbcTemplate.queryForList("SELECT resource_type, change_summary ->> 'from' AS first_day, "
                + "change_summary ->> 'rowCount' AS row_count FROM admin_audit_event "
                + "WHERE actor_user_id = ? AND action = 'chat_usage.export'", actor.id());
    }

    @Test
    void withoutTheIdentityKeyEmailsAreMaskedAndTheExportIsNotRecorded() {
        UserView heavy = member("usage-masked");
        seed(heavy.id(), UUID.randomUUID());
        UserView operator = userService.createUser(admin.id(), uniqueEmail("usage-no-pii"), "password123", "Staff",
                "PLATFORM_OPERATOR");
        String token = login(operator.email());

        String members = get(token, PATH + "/members" + RANGE, String.class).getBody();
        String file = get(token, PATH + "/export" + RANGE + "&by=member", String.class).getBody();

        assertThat(members).contains(PiiMask.email(heavy.email())).doesNotContain(heavy.email());
        assertThat(file).contains(PiiMask.email(heavy.email())).doesNotContain(heavy.email());
        assertThat(exportsBy(operator)).isEmpty();
    }

    @Test
    void anExportWithFullEmailsIsRecordedAndRefusedWhenItCannotBe() {
        UserView heavy = member("usage-recorded");
        seed(heavy.id(), UUID.randomUUID());
        String token = login(admin.email());

        get(token, PATH + "/export" + RANGE + "&by=day", String.class);
        assertThat(exportsBy(admin)).isEmpty();
        assertThat(get(token, PATH + "/export" + RANGE + "&by=member", String.class).getBody())
                .contains(heavy.email());
        assertThat(exportsBy(admin)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("resource_type", "chat_usage").containsEntry("first_day", "2031-03-01")
                .containsEntry("row_count", "2"));

        jdbcTemplate.execute("ALTER TABLE admin_audit_event RENAME TO admin_audit_event_away");
        ResponseEntity<String> refused;
        try {
            refused = get(token, PATH + "/export" + RANGE + "&by=member", String.class);
        } finally {
            jdbcTemplate.execute("ALTER TABLE admin_audit_event_away RENAME TO admin_audit_event");
        }
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(refused.getBody()).doesNotContain(heavy.email());
    }

    @Test
    void aBadRangeOrTableIsABadRequest() {
        String token = login(admin.email());

        for (String query : List.of("?from=2031-03-02&to=2031-03-01", "?from=2029-01-01&to=2031-03-01",
                "?from=yesterday", "/members?size=0", "/export?by=outcome", "/export")) {
            assertThat(get(token, PATH + query, String.class).getStatusCode()).as(query)
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void onlyAHolderOfTheModelViewKeyMayReadOrExport() {
        String member = login(member("usage-member").email());
        String support = login(userService.createUser(admin.id(), uniqueEmail("usage-support"), "password123", "Staff",
                "CUSTOMER_SUPPORT").email());
        String operator = login(userService.createUser(admin.id(), uniqueEmail("usage-operator"), "password123",
                "Staff", "PLATFORM_OPERATOR").email());

        for (String path : List.of(PATH, PATH + "/members", PATH + "/export?by=day")) {
            assertThat(get(member, path, String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(get(support, path, String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(get(operator, path, String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(restTemplate.getForEntity(path, String.class).getStatusCode())
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }
}
