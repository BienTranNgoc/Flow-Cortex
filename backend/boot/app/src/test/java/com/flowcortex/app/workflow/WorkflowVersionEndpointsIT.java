package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewStep;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.ProductVideoWorkflow;
import com.flowcortex.workflow.api.WorkflowView;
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
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * {@code /api/v1/workflows/{id}/versions}, {@code /hotfix}, {@code /diff}, {@code /published-version} and
 * {@code /pin} against the real, fully-wired app: status codes, the owner/non-owner split and the refusal shapes.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class WorkflowVersionEndpointsIT extends AbstractWorkflowHttpIT {

    private static final String NOT_OWNER = "Only the owner can change this workflow";
    private static final UUID SYSTEM_OWNER = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aSecondUnchangedSaveIsOkAndDeduplicated() {
        UserView owner = newUser("http-version-save");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
        String token = loginAs(owner);
        String path = "/api/v1/workflows/" + workflow.id() + "/versions";

        ResponseEntity<Map> first = call(HttpMethod.POST, path, token, Map.of("changelog", "first cut"), null);
        ResponseEntity<Map> second = call(HttpMethod.POST, path, token, null, null);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(first.getBody()).containsEntry("deduplicated", false);
        assertThat((Map<String, Object>) first.getBody().get("version"))
                .containsEntry("version", 1).containsEntry("source", "manual").containsEntry("changelog", "first cut");
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).containsEntry("deduplicated", true);
    }

    @Test
    void aLimitOverTheCapIs400NamingTheParameter() {
        UserView owner = newUser("http-version-limit");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));

        ResponseEntity<Map> response = call(HttpMethod.GET,
                "/api/v1/workflows/" + workflow.id() + "/versions?limit=101", loginAs(owner), null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) response.getBody().get("errors")).containsKey("limit");
    }

    @Test
    void aNonOwnerReadsAReleasedVersionAsASkeletonAndPinsIt() {
        UserView owner = newUser("http-version-owner");
        UserView member = newUser("http-version-member");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
        String ownerToken = loginAs(owner);
        String memberToken = loginAs(member);
        String base = "/api/v1/workflows/" + workflow.id();
        call(HttpMethod.PATCH, base + "/visibility", ownerToken, Map.of("visibility", "public"), null);

        ResponseEntity<Map> detail = call(HttpMethod.GET, base + "/versions/1", memberToken, null, null);
        ResponseEntity<Map> saveByMember = call(HttpMethod.POST, base + "/versions", memberToken, null, null);
        ResponseEntity<Map> pinned = call(HttpMethod.POST, base + "/pin", memberToken, Map.of("version", 1), null);
        ResponseEntity<Map> pin = call(HttpMethod.GET, base + "/pin", memberToken, null, null);
        ResponseEntity<Map> unpinned = call(HttpMethod.DELETE, base + "/pin", memberToken, null, null);
        ResponseEntity<Map> unpinnedAgain = call(HttpMethod.DELETE, base + "/pin", memberToken, null, null);

        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> snapshot = (Map<String, Object>) detail.getBody().get("snapshot");
        assertThat(snapshot).containsEntry("skeleton", true);
        assertThat((List<?>) snapshot.get("steps")).singleElement().satisfies(step ->
                assertThat((Map<String, Object>) step).containsEntry("config", null).containsEntry("inputRef", null));
        assertThat(saveByMember.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(pinned.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pin.getBody()).containsEntry("pinnedVersion", 1);
        assertThat(unpinned.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(unpinnedAgain.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void aWorkflowTheCallerCannotSeeIsNotFound() {
        UserView owner = newUser("http-version-hidden-owner");
        UserView stranger = newUser("http-version-hidden-stranger");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));

        ResponseEntity<Map> response = call(HttpMethod.GET, "/api/v1/workflows/" + workflow.id() + "/versions",
                loginAs(stranger), null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void anInvalidDiffSideIs400NamingTheParameter() {
        UserView owner = newUser("http-version-diff");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));

        ResponseEntity<Map> response = call(HttpMethod.GET,
                "/api/v1/workflows/" + workflow.id() + "/diff?source=nonsense", loginAs(owner), null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) response.getBody().get("errors")).containsKey("source");
    }

    @Test
    void renamingAPublishVersionIsRefusedInVietnameseForAVietnameseCaller() {
        UserView owner = newUser("http-version-vi");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
        String token = loginAs(owner);
        String base = "/api/v1/workflows/" + workflow.id();
        call(HttpMethod.PATCH, base + "/visibility", token, Map.of("visibility", "public"), null);

        ResponseEntity<Map> english = call(HttpMethod.PATCH, base + "/versions/1", token,
                Map.of("changelog", "renamed"), null);
        ResponseEntity<Map> vietnamese = call(HttpMethod.PATCH, base + "/versions/1", token,
                Map.of("changelog", "renamed"), "vi");

        assertThat(english.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat((Map<String, Object>) english.getBody().get("errors"))
                .containsEntry("source", "Only saved and hotfix versions can be renamed");
        assertThat(vietnamese.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat((Map<String, Object>) vietnamese.getBody().get("errors"))
                .containsEntry("source", "Chỉ phiên bản lưu thủ công và bản sửa nhanh mới được đổi tên");
    }

    @Test
    void aNonOwnerWhoCanSeeTheWorkflowCannotRename() {
        assertNonOwnerRefused(HttpMethod.PATCH, "/versions/1", Map.of("changelog", "mine now"));
    }

    @Test
    void aNonOwnerWhoCanSeeTheWorkflowCannotRollBack() {
        assertNonOwnerRefused(HttpMethod.POST, "/versions/1/rollback", null);
    }

    @Test
    void aNonOwnerWhoCanSeeTheWorkflowCannotHotfix() {
        assertNonOwnerRefused(HttpMethod.POST, "/hotfix", null);
    }

    @Test
    void aNonOwnerWhoCanSeeTheWorkflowCannotSetThePublishedVersion() {
        assertNonOwnerRefused(HttpMethod.PATCH, "/published-version", Map.of("versionId", UUID.randomUUID()));
    }

    @Test
    void aCallerWhoCannotSeeTheWorkflowCannotRename() {
        assertHiddenFromStranger(HttpMethod.PATCH, "/versions/1", Map.of("changelog", "mine now"));
    }

    @Test
    void aCallerWhoCannotSeeTheWorkflowCannotRollBack() {
        assertHiddenFromStranger(HttpMethod.POST, "/versions/1/rollback", null);
    }

    @Test
    void aCallerWhoCannotSeeTheWorkflowCannotHotfix() {
        assertHiddenFromStranger(HttpMethod.POST, "/hotfix", null);
    }

    @Test
    void aCallerWhoCannotSeeTheWorkflowCannotSetThePublishedVersion() {
        assertHiddenFromStranger(HttpMethod.PATCH, "/published-version", Map.of("versionId", UUID.randomUUID()));
    }

    @Test
    void theOwnerOfTheProductVideoWorkflowIsRefusedEveryVersionWriteWith409() {
        UserView owner = newUser("http-version-system");
        String token = loginAs(owner);
        String base = "/api/v1/workflows/" + ProductVideoWorkflow.ID;
        jdbc.update("UPDATE workflow SET owner_id = ? WHERE id = ?", owner.id(), ProductVideoWorkflow.ID);
        try {
            List<ResponseEntity<Map>> refused = List.of(
                    call(HttpMethod.PATCH, base + "/versions/1", token, Map.of("changelog", "x"), null),
                    call(HttpMethod.POST, base + "/versions/1/rollback", token, null, null),
                    call(HttpMethod.POST, base + "/hotfix", token, null, null),
                    call(HttpMethod.PATCH, base + "/published-version", token,
                            Map.of("versionId", UUID.randomUUID()), null));

            assertThat(refused).hasSize(4).allSatisfy(response -> {
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(response.getBody()).containsEntry("detail",
                        "This is a built-in workflow and cannot be changed").doesNotContainKey("code");
            });
        } finally {
            jdbc.update("UPDATE workflow SET owner_id = ? WHERE id = ?", SYSTEM_OWNER, ProductVideoWorkflow.ID);
        }
    }

    @Test
    void theOwnerPinningTheirOwnWorkflowIs422OnTheVersionField() {
        UserView owner = newUser("http-version-ownerpin");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
        String token = loginAs(owner);
        String base = "/api/v1/workflows/" + workflow.id();
        call(HttpMethod.PATCH, base + "/visibility", token, Map.of("visibility", "public"), null);

        ResponseEntity<Map> response = call(HttpMethod.POST, base + "/pin", token, Map.of("version", 1), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat((Map<String, Object>) response.getBody().get("errors")).containsEntry("version",
                "The owner always runs the live draft and cannot pin a version");
    }

    @Test
    void pinningAVersionThatWasNeverReleasedIs422OnTheVersionField() {
        UserView owner = newUser("http-version-unreleased");
        UserView member = newUser("http-version-unreleased-member");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
        String ownerToken = loginAs(owner);
        String base = "/api/v1/workflows/" + workflow.id();
        call(HttpMethod.PATCH, base + "/visibility", ownerToken, Map.of("visibility", "public"), null);
        workflowService.addStep(owner.id(), workflow.id(), new NewStep("second", "echo", null, null));
        ResponseEntity<Map> saved = call(HttpMethod.POST, base + "/versions", ownerToken, null, null);

        ResponseEntity<Map> response = call(HttpMethod.POST, base + "/pin", loginAs(member), Map.of("version", 2), null);

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat((Map<String, Object>) response.getBody().get("errors")).containsEntry("version",
                "That is not an available version of this workflow");
    }

    @Test
    void aNonOwnerCannotDiffTheLiveDraft() {
        UserView owner = newUser("http-version-draft-owner");
        UserView member = newUser("http-version-draft-member");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
        String base = "/api/v1/workflows/" + workflow.id();
        call(HttpMethod.PATCH, base + "/visibility", loginAs(owner), Map.of("visibility", "public"), null);

        ResponseEntity<Map> response = call(HttpMethod.GET, base + "/diff?source=draft&target=1", loginAs(member), null,
                null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).containsEntry("detail", "Only the owner can compare the live draft")
                .doesNotContainKey("code");
    }

    @Test
    void aBadTargetRefInADiffIs400NamingTheTargetParameter() {
        UserView owner = newUser("http-version-diff-target");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));

        ResponseEntity<Map> response = call(HttpMethod.GET,
                "/api/v1/workflows/" + workflow.id() + "/diff?source=draft&target=latest", loginAs(owner), null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) response.getBody().get("errors")).containsEntry("target",
                "Must be draft, published or a version number");
    }

    @Test
    void diffingPublishedBeforeAnyVersionExistsIs404NoneYet() {
        UserView owner = newUser("http-version-none-yet");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));

        ResponseEntity<Map> response = call(HttpMethod.GET,
                "/api/v1/workflows/" + workflow.id() + "/diff?source=published&target=draft", loginAs(owner), null,
                null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).containsEntry("detail", "This workflow has no published version yet")
                .doesNotContainKey("code");
    }

    @Test
    void aLimitOfZeroIs400NamingTheParameter() {
        UserView owner = newUser("http-version-limit-zero");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));

        ResponseEntity<Map> response = call(HttpMethod.GET,
                "/api/v1/workflows/" + workflow.id() + "/versions?limit=0", loginAs(owner), null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) response.getBody().get("errors")).containsKey("limit");
    }

    /** A public workflow, so the member sees it; the member's write on {@code route} is 403 with no code. */
    private void assertNonOwnerRefused(HttpMethod method, String route, Object body) {
        UserView owner = newUser("http-version-nonowner-owner");
        UserView member = newUser("http-version-nonowner-member");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
        String base = "/api/v1/workflows/" + workflow.id();
        call(HttpMethod.PATCH, base + "/visibility", loginAs(owner), Map.of("visibility", "public"), null);

        ResponseEntity<Map> response = call(method, base + route, loginAs(member), body, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).containsEntry("detail", NOT_OWNER).doesNotContainKey("code");
    }

    /** A private workflow, so the stranger cannot see it; the write on {@code route} is 404, never 403. */
    private void assertHiddenFromStranger(HttpMethod method, String route, Object body) {
        UserView owner = newUser("http-version-hidden-w-owner");
        UserView stranger = newUser("http-version-hidden-w-stranger");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));

        ResponseEntity<Map> response = call(method, "/api/v1/workflows/" + workflow.id() + route, loginAs(stranger),
                body, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).doesNotContainKey("code");
    }

    private ResponseEntity<Map> call(HttpMethod method, String path, String token, Object body, String language) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        if (language != null) {
            headers.set(HttpHeaders.ACCEPT_LANGUAGE, language);
        }
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
    }
}
