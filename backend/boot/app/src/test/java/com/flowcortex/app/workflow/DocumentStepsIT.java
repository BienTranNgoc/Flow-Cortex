package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** The text, document and export steps through the real engine, object store and HTTP endpoints. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "flowcortex.media.upload.content-check.enabled=true")
@AutoConfigureTestRestTemplate
class DocumentStepsIT extends AbstractWorkflowHttpIT {

    private static final String PDF = "application/pdf";

    @Autowired
    private JdbcTemplate jdbc;

    record UploadRequestView(String fileName, Long size) {
    }

    record UploadGrantView(UUID uploadId) {
    }

    record ProblemView(Map<String, String> errors) {
    }

    record StartedRunView(UUID id) {
    }

    record StartInputView(String startInput) {
    }

    record DownloadView(String url) {
    }

    @Test
    void anUploadedPdfIsReadForTheNextStepAndOneWithoutTextStopsWithAPlainCode() {
        UserView user = newUser("doc-read");
        String token = loginAs(user);
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("Read", "document.read", null),
                new NewWorkflowStep("Show", "echo", "{step:1.text}"));

        assertThat(get("/api/v1/workflows/" + workflow.id(), token, StartInputView.class).getBody().startInput())
                .isEqualTo("document");
        RunView read = runToEnd(user, token, workflow,
                uploaded(user, token, "a.pdf", PDF, pdf("Hello document")), "a.pdf");
        RunView scan = runToEnd(user, token, workflow, uploaded(user, token, "scan.pdf", PDF, pdf("")), "scan.pdf");

        assertThat(read.steps().get(1).output()).isEqualTo("Hello document");
        assertThat(scan.status()).isEqualTo("error");
        assertThat(scan.steps().getFirst().errorCode()).isEqualTo("document_no_text");
    }

    @Test
    void aFileOfTheWrongKindIsRefusedAtRunStartBothWays() {
        UserView user = newUser("doc-kind");
        String token = loginAs(user);
        WorkflowView documents = newWorkflow(user.id(), false, new NewWorkflowStep("Read", "document.read", null));
        WorkflowView videos = newWorkflow(user.id(), false, new NewWorkflowStep("Inspect", "probe", null));
        byte[] text = "not a document".getBytes(StandardCharsets.UTF_8);

        assertRefused(start(token, documents, uploaded(user, token, "clip.mp4", "video/mp4", text), "clip.mp4"));
        assertRefused(start(token, videos, uploaded(user, token, "a.pdf", PDF, "%PDF-1.7".getBytes(
                StandardCharsets.US_ASCII)), "a.pdf"));
        ResponseEntity<ProblemView> renamed = start(token, documents, uploaded(user, token, "a.pdf", PDF, text),
                "a.pdf");
        assertRefused(renamed);
        assertThat(renamed.getBody().errors()).containsEntry("uploadId",
                "This file isn't a valid document. Accepted: .pdf, .docx, .xlsx.");
        assertRefused(post("/api/v1/workflows/" + documents.id() + "/runs", token, Map.of("input", "hi"),
                ProblemView.class));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id IN (?, ?)", Long.class,
                documents.id(), videos.id())).isZero();
    }

    @Test
    void anExportIsDownloadedByItsOwnerAndByNobodyElse() throws Exception {
        UserView user = newUser("export-owner");
        String token = loginAs(user);
        WorkflowView workflow = newWorkflow(user.id(), false,
                new NewWorkflowStep("Text", "fixed.text", null, "{\"text\":\"[{\\\"Tên\\\":\\\"=1+1\\\"}]\"}"),
                new NewWorkflowStep("Export", "csv.export", null, "{\"fileName\":\"Danh sách\"}"),
                new NewWorkflowStep("Print", "pdf.export", "{step:1}", null));

        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                Map.of("input", "go"), StartedRunView.class);
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        RunView run = awaitEnd(user, started.getBody().id());

        assertThat(run.status()).isEqualTo("completed");
        String path = "/api/v1/runs/" + run.id() + "/steps/2/outputs/Danh-sach.csv/url";
        DownloadView download = get(path, token, DownloadView.class).getBody();
        HttpResponse<String> file = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(download.url())).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(file.body()).isEqualTo("\uFEFFTên\r\n'=1+1\r\n");
        assertThat(get("/api/v1/runs/" + run.id() + "/steps/3/outputs/export.pdf/url", token, DownloadView.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(path, loginAs(newUser("export-other")), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void theOwnerSavesATemplateAndAnotherMemberRunningTheWorkflowCannot() {
        UserView owner = newUser("template-owner");
        UserView other = newUser("template-other");
        WorkflowView workflow = newWorkflow(owner.id(), true,
                new NewWorkflowStep("Check", "text.validate", null, "{\"maxLength\":20}"),
                new NewWorkflowStep("Save", "save_template", null, "{\"key\":\"promo\"}"));

        RunView saved = awaitEnd(owner, startText(loginAs(owner), workflow, "Spring sale"));
        RunView refused = awaitEnd(other, startText(loginAs(other), workflow, "Hacked"));
        RunView tooLong = awaitEnd(owner, startText(loginAs(owner), workflow, "x".repeat(21)));

        assertThat(saved.status()).isEqualTo("completed");
        assertThat(refused.steps().get(1).errorCode()).isEqualTo("save_template_not_owner");
        assertThat(tooLong.steps().getFirst().errorCode()).isEqualTo("text_validation_failed");
        assertThat(jdbc.queryForObject("SELECT value->'data'->>'text' FROM workflow_data_store "
                + "WHERE workflow_id = ? AND key = 'promo' AND data_type = 'template'", String.class, workflow.id()))
                .isEqualTo("Spring sale");
    }

    private UUID startText(String token, WorkflowView workflow, String input) {
        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                Map.of("input", input), StartedRunView.class);
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        return started.getBody().id();
    }

    private ResponseEntity<ProblemView> start(String token, WorkflowView workflow, UUID uploadId, String name) {
        return post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                Map.of("uploadId", uploadId, "originalName", name), ProblemView.class);
    }

    private static void assertRefused(ResponseEntity<ProblemView> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().errors()).containsKey("uploadId");
    }

    private RunView runToEnd(UserView user, String token, WorkflowView workflow, UUID uploadId, String name) {
        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                Map.of("uploadId", uploadId, "originalName", name), StartedRunView.class);
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        return awaitEnd(user, started.getBody().id());
    }

    private RunView awaitEnd(UserView user, UUID runId) {
        return awaitTerminal(user.id(), runId);
    }

    /** One page that draws {@code text}; a reader rebuilds the cross-reference table the file leaves out. */
    private static byte[] pdf(String text) {
        String content = "BT /F1 12 Tf 10 100 Td (" + text + ") Tj ET";
        return ("%PDF-1.4\n1 0 obj\n<</Type/Catalog/Pages 2 0 R>>\nendobj\n"
                + "2 0 obj\n<</Type/Pages/Kids[3 0 R]/Count 1>>\nendobj\n"
                + "3 0 obj\n<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 200]/Contents 4 0 R"
                + "/Resources<</Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>>>>>>>\nendobj\n"
                + "4 0 obj\n<</Length " + content.length() + ">>\nstream\n" + content + "\nendstream\nendobj\n"
                + "trailer\n<</Root 1 0 R/Size 5>>\n%%EOF\n").getBytes(StandardCharsets.US_ASCII);
    }

    /** Grants an upload for {@code fileName} and stores {@code body} at its key as the browser's PUT would. */
    private UUID uploaded(UserView user, String token, String fileName, String mime, byte[] body) {
        ResponseEntity<UploadGrantView> grant = post("/api/v1/uploads", token,
                new UploadRequestView(fileName, (long) body.length), UploadGrantView.class);
        assertThat(grant.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID uploadId = grant.getBody().uploadId();
        try (S3Client store = objectStore()) {
            store.putObject(o -> o.bucket(UPLOAD_BUCKET).key(user.id() + "/" + uploadId).contentType(mime),
                    RequestBody.fromBytes(body));
        }
        return uploadId;
    }
}
