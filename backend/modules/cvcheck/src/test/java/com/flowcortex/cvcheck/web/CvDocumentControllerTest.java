package com.flowcortex.cvcheck.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.cvcheck.api.CvCheckRunRecorder;
import com.flowcortex.cvcheck.api.CvCheckRunRecorder.RecordedCheck;
import com.flowcortex.cvcheck.application.CvDocumentService;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvDocumentView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

class CvDocumentControllerTest {

    private static final String CV = """
            Nguyen Van An - Java Backend Developer
            Email: an@example.com | Phone: 0912345678 | github.com/an-dev
            EXPERIENCE
            Software Engineer at ABC Corp (2022 - 2025). Built REST APIs with Java, Spring Boot, PostgreSQL and Redis.
            Improved API response latency by 50% and automated CI/CD pipelines with Docker and GitHub Actions.
            EDUCATION
            Bachelor of Information Technology - University of Technology.
            SKILLS
            Java, Spring Boot, PostgreSQL, Redis, Docker, Git.
            """;

    private final CvDocumentService documents = mock(CvDocumentService.class);
    private final CvCheckRunRecorder runs = mock(CvCheckRunRecorder.class);
    private final CvDocumentController controller = new CvDocumentController(documents, runs);
    private final UUID member = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(member.toString()).build();
    private final CvDocumentView view = new CvDocumentView(UUID.randomUUID(), run, "cv.pdf", 1, Instant.EPOCH,
            Instant.EPOCH, List.of(), List.of(), List.of());

    @BeforeEach
    void aRecordedRunWithoutADocument() {
        when(documents.findByRun(member, run)).thenReturn(Optional.empty());
        when(runs.findCompletedReport(run, member))
                .thenReturn(Optional.of(new RecordedCheck("cv.pdf", "{\"overallScore\":80}")));
    }

    private void refuses(MultipartFile file, String text, HttpStatus status, String reason) {
        assertThatThrownBy(() -> controller.open(jwt, run, file, text))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(status.value());
                    assertThat(e.getReason()).isEqualTo(reason);
                });
        verify(documents, never()).open(any(), any(), any(), any(), any());
    }

    private static MockMultipartFile pdf(byte[] bytes) {
        return new MockMultipartFile("cvFile", "cv.pdf", "application/pdf", bytes);
    }

    private static byte[] blankPdf(int pages) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                document.addPage(new PDPage());
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void opensTheDocumentFromTheFullTextAndAnswers201() {
        when(documents.open(member, run, "cv.pdf", "{\"overallScore\":80}", CV.strip()))
                .thenReturn(new CvDocumentService.Opened(view, true));

        var response = controller.open(jwt, run, null, CV.replace("\n", "\r\n"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isEqualTo(view);
    }

    @Test
    void answersAnExistingDocumentWithoutReadingTheSentCv() {
        when(documents.findByRun(member, run)).thenReturn(Optional.of(view));

        var response = controller.open(jwt, run, pdf("not a pdf".getBytes(StandardCharsets.UTF_8)), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(view);
        verify(runs, never()).findCompletedReport(any(), any());
    }

    @Test
    void refusesARunThatCannotBeUsed() {
        when(runs.findCompletedReport(run, member)).thenReturn(Optional.empty());

        refuses(null, CV, HttpStatus.NOT_FOUND, "cv-run-not-found");
    }

    @Test
    void refusesACvThatCannotBeRead() throws IOException {
        refuses(pdf("not a pdf".getBytes(StandardCharsets.UTF_8)), null, HttpStatus.BAD_REQUEST, "cv-file-invalid");
        refuses(pdf(blankPdf(1)), null, HttpStatus.UNPROCESSABLE_CONTENT, "cv-no-text");
        refuses(pdf(blankPdf(9)), null, HttpStatus.UNPROCESSABLE_CONTENT, "cv-not-a-cv");
        refuses(null, "Invoice 999, amount due 200 USD", HttpStatus.UNPROCESSABLE_CONTENT, "cv-not-a-cv");
        refuses(null, CV + "x".repeat(40_000), HttpStatus.BAD_REQUEST, "cv-too-long");
        refuses(null, null, HttpStatus.BAD_REQUEST, "cvFile or cvText must be provided");
    }

    @Test
    void theSwitchStopsOpeningReadingAndSavingButNotDeletion() {
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "cv-studio-disabled"))
                .when(documents).requireEnabled();
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> controller.open(jwt, run, null, CV)).hasMessageContaining("cv-studio-disabled");
        assertThatThrownBy(() -> controller.read(jwt, id)).hasMessageContaining("cv-studio-disabled");
        assertThatThrownBy(() -> controller.list(jwt, null)).hasMessageContaining("cv-studio-disabled");
        assertThatThrownBy(() -> controller.save(jwt, id,
                new CvDocumentController.SaveCvDocumentRequest(1, List.of(), List.of(), null)))
                .hasMessageContaining("cv-studio-disabled");
        assertThatThrownBy(() -> controller.versions(jwt, id)).hasMessageContaining("cv-studio-disabled");

        controller.delete(jwt, id);
        controller.deleteAll(jwt);

        verify(documents).delete(member, id);
        verify(documents).deleteAll(member);
    }
}
