package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * A workflow's input form over HTTP: who may set it, how a run, a batch and a schedule are checked against it, how
 * a step reads one answer, and that versions, forks and exported files carry it.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.workflow.schedules.enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000",
        "flowcortex.workflow.batch.dispatch-enabled=false"})
@AutoConfigureTestRestTemplate
class WorkflowInputFormStartRunIT extends AbstractWorkflowHttpIT {

    private static final String ADMIN = "/api/v1/admin/workflows";
    private static final Map<String, Object> TOPIC = field("topic", "Topic", "short_text", true);
    private static final Map<String, Object> COUNT = with(field("count", "How many", "number", false),
            Map.of("defaultValue", "3", "min", 1, "max", 9));

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aStepReadsOneAnswerByItsKeyAndAnEmptyFieldTakesItsDefault() {
        UserView ana = newUser("form-start");
        String token = loginAs(ana);
        UUID workflow = workflowWithForm(token, List.of(TOPIC, COUNT), "{input:topic}", "{input:count}");

        ResponseEntity<Map> started = start(workflow, token, Map.of("values", Map.of("topic", " Green tea ")));

        assertThat(started.getStatusCode()).as(String.valueOf(started.getBody())).isEqualTo(HttpStatus.OK);
        UUID run = UUID.fromString((String) started.getBody().get("id"));
        var done = awaitTerminal(ana.id(), run);
        assertThat(done.status()).isEqualTo("completed");
        assertThat(done.steps().get(0).input()).isEqualTo("Green tea");
        assertThat(done.steps().get(1).input()).isEqualTo("3");
        assertThat(done.input()).isEqualTo("Topic: Green tea\nHow many: 3");
    }

    @Test
    void everyRefusedAnswerIsNamedAndNoRunIsCreated() {
        UserView ana = newUser("form-refused");
        String token = loginAs(ana);
        UUID workflow = workflowWithForm(token, List.of(TOPIC, COUNT), "{input:topic}");

        ResponseEntity<Map> refused = start(workflow, token,
                Map.of("values", Map.of("topic", "  ", "count", 12, "other", "x")));

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refused.getBody()).containsEntry("code", "INPUT_FORM_INVALID");
        assertThat(errors(refused)).containsOnlyKeys("values.topic", "values.count", "values.other");
        assertThat(code(start(workflow, token, Map.of("input", "{\"topic\":\"x\"}")))).isEqualTo("INPUT_FORM_INVALID");
        assertThat(runsOf(workflow)).isZero();
    }

    @Test
    void aWorkflowWithoutAFormStartsFromItsTextAndRefusesAnswers() {
        UserView ana = newUser("form-none");
        String token = loginAs(ana);
        UUID workflow = workflowWithSteps(token, (String) null);

        ResponseEntity<Map> plain = start(workflow, token, Map.of("input", "hello"));
        ResponseEntity<Map> answers = start(workflow, token, Map.of("values", Map.of("topic", "x")));

        assertThat(plain.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(plain.getBody()).containsEntry("input", "hello");
        assertThat(code(answers)).isEqualTo("INPUT_FORM_CHANGED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ? "
                + "AND input_values IS NOT NULL", Integer.class, workflow)).isZero();
    }

    @Test
    void onlyTheOwnerSetsTheFormAndABadFieldIsNamedByItsPosition() {
        UserView ana = newUser("form-owner");
        UserView ben = userService.createUser(ana.id(), uniqueEmail("form-member"), "password123", "Ben", "MEMBER");
        String token = loginAs(ana);
        UUID workflow = workflowWithSteps(token, (String) null);
        jdbc.update("UPDATE workflow SET status = 'published', visibility = 'public' WHERE id = ?", workflow);
        jdbc.update("UPDATE workflow SET published_version_id = NULL WHERE id = ?", workflow);

        assertThat(setForm(workflow, loginAs(ben), List.of(TOPIC)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(setForm(workflow, null, List.of(TOPIC)).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ResponseEntity<Map> bad = setForm(workflow, token,
                List.of(TOPIC, field("topic", "Again", "short_text", false), field("Bad Key", "", "color", false)));

        assertThat(bad.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(errors(bad)).containsOnlyKeys("fields[1].key", "fields[2].key", "fields[2].label",
                "fields[2].type");
        assertThat(jdbc.queryForObject("SELECT input_form IS NULL FROM workflow WHERE id = ?", Boolean.class,
                workflow)).isTrue();
    }

    @Test
    void aStepCannotReadAnUnknownFieldAndAFieldInUseCannotBeRemoved() {
        UserView ana = newUser("form-reference");
        String token = loginAs(ana);
        UUID workflow = workflowWithForm(token, List.of(TOPIC), "{input:topic}");

        ResponseEntity<Map> unknown = addStep(workflow, token, "{input:colour}");
        ResponseEntity<Map> removed = setForm(workflow, token, List.of());

        assertThat(code(unknown)).isEqualTo("WORKFLOW_STEP_REFERENCE_INVALID");
        assertThat(errors(unknown)).containsOnlyKeys("inputRef");
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(errors(removed)).containsOnlyKeys("fields");
    }

    @Test
    void aRestoredVersionBringsItsFormBackAndTheDiffSaysTheFormChanged() {
        UserView ana = newUser("form-version");
        String token = loginAs(ana);
        UUID workflow = workflowWithForm(token, List.of(TOPIC), "{input:topic}");
        String path = "/api/v1/workflows/" + workflow;
        assertThat(call(HttpMethod.POST, path + "/versions", token, null).getStatusCode().is2xxSuccessful()).isTrue();
        setForm(workflow, token, List.of(TOPIC, COUNT));

        ResponseEntity<Map> diff = call(HttpMethod.GET, path + "/diff?source=1&target=draft", token, null);
        assertThat(diff.getBody()).containsEntry("inputFormChanged", true);

        ResponseEntity<Map> restored = call(HttpMethod.POST, path + "/versions/1/rollback", token, null);
        assertThat(restored.getStatusCode().is2xxSuccessful()).as(String.valueOf(restored.getBody())).isTrue();
        assertThat(keysOf(call(HttpMethod.GET, path, token, null))).containsExactly("topic");
    }

    @Test
    void aForkAndAnImportedFileCarryTheForm() {
        UserView ana = newUser("form-carry");
        UserView ben = userService.createUser(ana.id(), uniqueEmail("form-forker"), "password123", "Ben", "MEMBER");
        String token = loginAs(ana);
        UUID workflow = workflowWithForm(token, List.of(TOPIC, COUNT), "{input:topic}");
        jdbc.update("UPDATE workflow SET allow_fork = true, visibility = 'public' WHERE id = ?", workflow);
        call(HttpMethod.PATCH, "/api/v1/workflows/" + workflow, token, Map.of("status", "published"));

        ResponseEntity<Map> forked = call(HttpMethod.POST, "/api/v1/workflows/" + workflow + "/fork", loginAs(ben),
                null);
        String file = exchange(HttpMethod.GET, ADMIN + "/" + workflow + "/export", token, null, String.class)
                .getBody();
        ResponseEntity<Map> review = call(HttpMethod.POST, ADMIN + "/import/review", token, file);
        ResponseEntity<Map> imported = call(HttpMethod.POST, ADMIN + "/import", token,
                Map.of("token", String.valueOf(review.getBody().get("token"))));

        assertThat(forked.getStatusCode()).as(String.valueOf(forked.getBody())).isEqualTo(HttpStatus.CREATED);
        assertThat(keysOf(forked)).containsExactly("topic", "count");
        assertThat(review.getBody()).as(String.valueOf(review.getBody())).containsEntry("blocked", false);
        assertThat(keysOf(imported)).containsExactly("topic", "count");
    }

    @Test
    void aBatchReadsItsColumnsByFieldAndRefusesTheWholeTableForOneBadCell() {
        UserView ana = newUser("form-batch");
        String token = loginAs(ana);
        UUID workflow = workflowWithForm(token, List.of(TOPIC, COUNT), "{input:topic}");
        String path = "/api/v1/workflows/" + workflow + "/batches";

        ResponseEntity<Map> refused = call(HttpMethod.POST, path, token,
                Map.of("content", "topic,count\ntea,4\ncoffee,99", "format", "csv"));
        ResponseEntity<Map> created = call(HttpMethod.POST, path, token,
                Map.of("content", "Topic,How many\ntea,4\ncoffee,", "format", "csv", "skipFirstLine", true));

        assertThat(errors(refused)).containsOnlyKeys("rows[1].values.count");
        assertThat(created.getStatusCode()).as(String.valueOf(created.getBody())).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).containsEntry("totalRows", 2);
        assertThat(jdbc.queryForList("SELECT r.input FROM batch_run_row r JOIN batch_run b ON b.id = r.batch_id "
                + "WHERE b.workflow_id = ? AND b.form_input ORDER BY r.row_index", String.class, workflow))
                .containsExactly("{\"topic\":\"tea\",\"count\":\"4\"}", "{\"topic\":\"coffee\"}");
    }

    @Test
    void aScheduleKeepsItsAnswersRunsWithThemAndIsRefusedOnceTheFormIsGone() {
        UserView ana = newUser("form-schedule");
        String token = loginAs(ana);
        UUID workflow = workflowWithForm(token, List.of(TOPIC), (String) null);
        String path = "/api/v1/workflows/" + workflow + "/schedule";

        ResponseEntity<Map> refused = call(HttpMethod.PUT, path, token, Map.of("frequency", "daily", "time", "08:00"));
        ResponseEntity<Map> stored = call(HttpMethod.PUT, path, token,
                Map.of("frequency", "daily", "time", "08:00", "values", Map.of("topic", "Tea")));
        ResponseEntity<Map> ran = call(HttpMethod.POST, path + "/run-now", token, null);
        setForm(workflow, token, List.of());
        ResponseEntity<Map> afterwards = call(HttpMethod.POST, path + "/run-now", token, null);

        assertThat(code(refused)).isEqualTo("INPUT_FORM_INVALID");
        assertThat(stored.getStatusCode()).as(String.valueOf(stored.getBody())).isEqualTo(HttpStatus.OK);
        assertThat(stored.getBody()).containsEntry("values", Map.of("topic", "Tea")).containsEntry("input", null);
        assertThat(ran.getStatusCode().is2xxSuccessful()).as(String.valueOf(ran.getBody())).isTrue();
        assertThat(ran.getBody()).containsEntry("input", "Tea");
        assertThat(code(afterwards)).isEqualTo("INPUT_FORM_CHANGED");
    }

    @Test
    void anotherMembersFileIsRefusedAndNoRunIsCreated() {
        UserView ana = newUser("form-file");
        UserView ben = userService.createUser(ana.id(), uniqueEmail("form-stranger"), "password123", "Ben", "MEMBER");
        String token = loginAs(ana);
        UUID workflow = createDraft(token);
        setForm(workflow, token, List.of(field("doc", "Document", "file", true)));
        ResponseEntity<Map> added = call(HttpMethod.POST, "/api/v1/workflows/" + workflow + "/steps", token,
                Map.of("type", "document.read"));
        assertThat(added.getStatusCode()).as(String.valueOf(added.getBody())).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Map> refused = start(workflow, token,
                Map.of("values", Map.of("doc", uploadedBy(ben).toString())));
        assertThat(refused.getStatusCode()).as(String.valueOf(refused.getBody()))
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(errors(refused)).containsOnlyKeys("values.doc");
        assertThat(runsOf(workflow)).isZero();

        ResponseEntity<Map> own = start(workflow, token,
                Map.of("values", Map.of("doc", uploadedBy(ana).toString())));
        assertThat(own.getStatusCode()).as(String.valueOf(own.getBody())).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aNestedCallAnswersTheFormWithAJsonObjectAndAnyOtherInputFailsTheStep() {
        UserView ana = newUser("form-nested");
        String token = loginAs(ana);
        UUID child = workflowWithForm(token, List.of(TOPIC, COUNT), "{input:topic}", "{input:count}");
        UUID parent = createDraft(token);
        ResponseEntity<Map> added = call(HttpMethod.POST, "/api/v1/workflows/" + parent + "/steps", token,
                Map.of("type", "workflow.call", "config", Map.of("workflowId", child.toString())));
        assertThat(added.getStatusCode()).as(String.valueOf(added.getBody())).isEqualTo(HttpStatus.CREATED);

        var answered = awaitTerminal(ana.id(), startedId(parent, token, "{\"topic\":\"Tea\"}"));
        var refused = awaitTerminal(ana.id(), startedId(parent, token, "just tea"));

        assertThat(answered.status()).isEqualTo("completed");
        assertThat(jdbc.queryForList("SELECT s.input FROM run_step s JOIN workflow_run r ON r.id = s.run_id "
                + "WHERE r.parent_run_id = ? ORDER BY s.step_order", String.class, answered.id()))
                .containsExactly("Tea", "3");
        assertThat(refused.status()).isEqualTo("error");
        assertThat(refused.steps().getFirst().errorCode()).isEqualTo("workflow_call_child_input");
        assertThat(runsOf(child)).isEqualTo(1);
    }

    @Test
    void aRunStartedAgainReadsTheSameAnswers() {
        UserView ana = newUser("form-again");
        String token = loginAs(ana);
        UUID workflow = workflowWithForm(token, List.of(TOPIC), "{input:topic}", "{input:topic}");
        ResponseEntity<Map> first = start(workflow, token, Map.of("values", Map.of("topic", "Tea")));
        UUID failed = UUID.fromString((String) first.getBody().get("id"));
        awaitTerminal(ana.id(), failed);
        jdbc.update("UPDATE run_step SET status = 'error', output = NULL, error_code = 'lease_expired' "
                + "WHERE run_id = ? AND step_order = 2", failed);
        jdbc.update("UPDATE workflow_run SET status = 'error' WHERE id = ?", failed);

        ResponseEntity<Map> again = call(HttpMethod.POST, "/api/v1/runs/" + failed + "/retry", token, null);

        assertThat(again.getStatusCode().is2xxSuccessful()).as(String.valueOf(again.getBody())).isTrue();
        UUID second = UUID.fromString((String) again.getBody().get("id"));
        assertThat(second).isNotEqualTo(failed);
        var done = awaitTerminal(ana.id(), second);
        assertThat(done.status()).isEqualTo("completed");
        assertThat(done.steps().getLast().input()).isEqualTo("Tea");
        assertThat(jdbc.queryForList("SELECT input_values ->> 'topic' FROM workflow_run WHERE id IN (?, ?)",
                String.class, failed, second)).containsExactly("Tea", "Tea");
    }

    private void putEntry(UUID workflow, String key, String json, boolean marked) {
        jdbc.update("INSERT INTO workflow_data_store (id, workflow_id, key, data_type, value, size_bytes, created_at, "
                + "updated_at, readable_by_runners) VALUES (gen_random_uuid(), ?, ?, 'json', ?::jsonb, ?, now(), now(), "
                + "?)", workflow, key, json, json.length(), marked);
    }

    @Test
    void theStepsReadAnAnswerAnEntryAndAnOutputAndAReferenceInsideOneIsText() {
        UserView ana = newUser("form-three");
        String token = loginAs(ana);
        UUID workflow = workflowWithForm(token, List.of(TOPIC), "{input:topic}", "{data:tone}", "{step:1}",
                "{input:topic}");
        putEntry(workflow, "tone", "\"{input:topic}\"", false);

        ResponseEntity<Map> started = start(workflow, token, Map.of("values", Map.of("topic", "{data:tone}")));

        assertThat(started.getStatusCode()).as(String.valueOf(started.getBody())).isEqualTo(HttpStatus.OK);
        var done = awaitTerminal(ana.id(), UUID.fromString((String) started.getBody().get("id")));
        assertThat(done.status()).isEqualTo("completed");
        assertThat(done.steps()).extracting(step -> step.output())
                .containsExactly("{data:tone}", "{input:topic}", "{data:tone}", "{data:tone}");
    }

    @Test
    void aForkAndAnImportedFileCarryTheFormAndOnlyTheMarkedEntries() {
        UserView ana = newUser("form-store");
        UserView ben = userService.createUser(ana.id(), uniqueEmail("form-store-ben"), "password123", "Ben", "MEMBER");
        String token = loginAs(ana);
        UUID workflow = workflowWithForm(token, List.of(TOPIC), "{input:topic}", "{data:tone}");
        putEntry(workflow, "tone", "\"warm\"", true);
        putEntry(workflow, "notes", "\"token-123\"", false);
        jdbc.update("UPDATE workflow SET allow_fork = true, visibility = 'public' WHERE id = ?", workflow);
        call(HttpMethod.PATCH, "/api/v1/workflows/" + workflow, token, Map.of("status", "published"));

        ResponseEntity<Map> forked = call(HttpMethod.POST, "/api/v1/workflows/" + workflow + "/fork", loginAs(ben),
                null);
        String file = exchange(HttpMethod.GET, ADMIN + "/" + workflow + "/export", token, null, String.class)
                .getBody();
        ResponseEntity<Map> review = call(HttpMethod.POST, ADMIN + "/import/review", token, file);
        ResponseEntity<Map> imported = call(HttpMethod.POST, ADMIN + "/import", token,
                Map.of("token", String.valueOf(review.getBody().get("token"))));

        assertThat(file).doesNotContain("token-123");
        assertThat(review.getBody()).containsEntry("blocked", false).containsEntry("issues", List.of())
                .containsEntry("dataStoreKeys", List.of("tone"));
        for (ResponseEntity<Map> copy : List.of(forked, imported)) {
            assertThat(copy.getStatusCode()).as(String.valueOf(copy.getBody())).isEqualTo(HttpStatus.CREATED);
            assertThat(keysOf(copy)).containsExactly("topic");
            assertThat(jdbc.queryForList("SELECT key FROM workflow_data_store WHERE workflow_id = ?", String.class,
                    UUID.fromString((String) copy.getBody().get("id")))).containsExactly("tone");
        }
    }

    private UUID startedId(UUID workflow, String token, String input) {
        ResponseEntity<Map> started = start(workflow, token, Map.of("input", input));
        assertThat(started.getStatusCode()).as(String.valueOf(started.getBody())).isEqualTo(HttpStatus.OK);
        return UUID.fromString((String) started.getBody().get("id"));
    }

    private UUID uploadedBy(UserView member) {
        byte[] body = "%PDF-1.7\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        ResponseEntity<Map> grant = call(HttpMethod.POST, "/api/v1/uploads", loginAs(member),
                Map.of("fileName", "a.pdf", "size", body.length));
        assertThat(grant.getStatusCode()).as(String.valueOf(grant.getBody())).isEqualTo(HttpStatus.CREATED);
        UUID uploadId = UUID.fromString((String) grant.getBody().get("uploadId"));
        try (S3Client store = objectStore()) {
            store.putObject(o -> o.bucket(UPLOAD_BUCKET).key(member.id() + "/" + uploadId)
                    .contentType("application/pdf"), RequestBody.fromBytes(body));
        }
        return uploadId;
    }

    private UUID workflowWithForm(String token, List<Map<String, Object>> fields, String... inputRefs) {
        UUID workflow = createDraft(token);
        ResponseEntity<Map> set = setForm(workflow, token, fields);
        assertThat(set.getStatusCode()).as(String.valueOf(set.getBody())).isEqualTo(HttpStatus.OK);
        addSteps(workflow, token, inputRefs);
        return workflow;
    }

    private UUID workflowWithSteps(String token, String... inputRefs) {
        UUID workflow = createDraft(token);
        addSteps(workflow, token, inputRefs);
        return workflow;
    }

    private UUID createDraft(String token) {
        return UUID.fromString((String) call(HttpMethod.POST, "/api/v1/workflows", token, Map.of("name", "Form"))
                .getBody().get("id"));
    }

    private void addSteps(UUID workflow, String token, String... inputRefs) {
        for (String inputRef : inputRefs) {
            ResponseEntity<Map> added = addStep(workflow, token, inputRef);
            assertThat(added.getStatusCode()).as(String.valueOf(added.getBody())).isEqualTo(HttpStatus.CREATED);
        }
    }

    private ResponseEntity<Map> addStep(UUID workflow, String token, String inputRef) {
        Map<String, Object> step = new LinkedHashMap<>(Map.of("type", "echo"));
        if (inputRef != null) {
            step.put("inputRef", inputRef);
        }
        return call(HttpMethod.POST, "/api/v1/workflows/" + workflow + "/steps", token, step);
    }

    private ResponseEntity<Map> setForm(UUID workflow, String token, List<Map<String, Object>> fields) {
        return call(HttpMethod.PUT, "/api/v1/workflows/" + workflow + "/input-form", token, Map.of("fields", fields));
    }

    private ResponseEntity<Map> start(UUID workflow, String token, Map<String, Object> body) {
        return call(HttpMethod.POST, "/api/v1/workflows/" + workflow + "/runs", token, body);
    }

    private int runsOf(UUID workflow) {
        return jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ?", Integer.class, workflow);
    }

    private static List<String> keysOf(ResponseEntity<Map> workflow) {
        return ((List<Map<String, Object>>) workflow.getBody().get("inputFields")).stream()
                .map(field -> (String) field.get("key")).toList();
    }

    private static Map<String, Object> errors(ResponseEntity<Map> problem) {
        return (Map<String, Object>) problem.getBody().get("errors");
    }

    private static Object code(ResponseEntity<Map> problem) {
        return problem.getBody().get("code");
    }

    private static Map<String, Object> field(String key, String label, String type, boolean required) {
        return Map.of("key", key, "label", label, "type", type, "required", required);
    }

    private static Map<String, Object> with(Map<String, Object> field, Map<String, Object> more) {
        Map<String, Object> all = new LinkedHashMap<>(field);
        all.putAll(more);
        return all;
    }

    private ResponseEntity<Map> call(HttpMethod method, String path, String token, Object body) {
        return exchange(method, path, token, body, Map.class);
    }

    private <T> ResponseEntity<T> exchange(HttpMethod method, String path, String token, Object body, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), type);
    }
}
