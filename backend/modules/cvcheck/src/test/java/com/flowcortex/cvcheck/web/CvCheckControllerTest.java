package com.flowcortex.cvcheck.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.cvcheck.application.CvCheckMetering;
import com.flowcortex.cvcheck.application.CvCheckMetering.Capability;
import com.flowcortex.cvcheck.application.CvCheckMetering.Charge;
import com.flowcortex.cvcheck.application.CvCheckService;
import com.flowcortex.cvcheck.application.CvCheckService.Outcome;
import com.flowcortex.cvcheck.application.CvCheckService.Refusal;
import com.flowcortex.cvcheck.application.CvJobRecommendationService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class CvCheckControllerTest {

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

    private final ObjectMapper json = new ObjectMapper();
    private final CvCheckService service = mock(CvCheckService.class);
    private final CvJobRecommendationService jobs = mock(CvJobRecommendationService.class);
    private final CvCheckMetering metering = mock(CvCheckMetering.class);
    private final CvCheckController controller = new CvCheckController(service, jobs, metering);
    private final UUID member = UUID.randomUUID();
    private final Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(member.toString()).build();
    private final Charge charge = new Charge(member, Capability.CHECK, UUID.randomUUID(), LocalDate.of(2026, 11, 28));

    private ObjectNode report() {
        return json.createObjectNode().put("overallScore", 80);
    }

    private static ResponseStatusException status(Throwable thrown) {
        assertThat(thrown).isInstanceOf(ResponseStatusException.class);
        return (ResponseStatusException) thrown;
    }

    @Test
    void theKillSwitchStopsTheCallBeforeAnythingIsSpent() {
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "cv-check-disabled"))
                .when(metering).requireEnabled();

        assertThatThrownBy(() -> controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en")))
                .isInstanceOf(ResponseStatusException.class);

        verify(metering, never()).acquireMinute(any());
        verify(metering, never()).charge(any(), any());
        verifyNoInteractions(service);
    }

    @Test
    void theMinuteBudgetIsTakenForTheMemberInTheToken() {
        when(metering.charge(member, Capability.CHECK)).thenReturn(charge);
        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Report(report()));

        controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en"));

        verify(metering).acquireMinute(member);
    }

    @Test
    void aTextThatIsNotACvIsRefusedBeforeItIsCharged() {
        assertThatThrownBy(() -> controller.check(jwt,
                new CvCheckController.CheckRequest("Invoice #999 Amount due 200 USD", null, "en")))
                .satisfies(e -> {
                    assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(status(e).getReason()).isEqualTo("cv-not-a-cv");
                });

        verify(metering, never()).charge(any(), any());
    }

    @Test
    void aTextOrJobDescriptionOverTheLimitIsRefusedWithItsOwnCodeBeforeItIsCharged() {
        assertThatThrownBy(() -> controller.check(jwt,
                new CvCheckController.CheckRequest("x".repeat(CvCheckService.MAX_CV_CHARS + 1), null, "en")))
                .satisfies(e -> assertThat(status(e).getReason()).startsWith("cv-too-long"));
        assertThatThrownBy(() -> controller.check(jwt,
                new CvCheckController.CheckRequest(CV, "x".repeat(CvCheckService.MAX_JD_CHARS + 1), "en")))
                .satisfies(e -> assertThat(status(e).getReason()).startsWith("jd-too-long"));

        verify(metering, never()).charge(any(), any());
    }

    @Test
    void aDeliveredReportKeepsTheCharge() {
        when(metering.charge(member, Capability.CHECK)).thenReturn(charge);
        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Report(report()));

        assertThat(controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en")).getBody()
                .path("overallScore").asInt()).isEqualTo(80);

        verify(metering, never()).refund(any());
        verify(metering, never()).refundCredits(any());
    }

    @Test
    void aProviderOutageGivesBackTheCreditsAndTheQuota() {
        when(metering.charge(member, Capability.CHECK)).thenReturn(charge);
        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Refused(Refusal.UNAVAILABLE));

        assertThatThrownBy(() -> controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));

        verify(metering).refund(charge);
    }

    @Test
    void aRefusalOfTheContentGivesBackTheCreditsButKeepsTheQuota() {
        when(metering.charge(member, Capability.CHECK)).thenReturn(charge);
        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Refused(Refusal.NOT_A_CV, "a JD"));

        assertThatThrownBy(() -> controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));

        verify(metering).refundCredits(charge);
        verify(metering, never()).refund(any());
    }

    @Test
    void aFailureInTheServiceGivesBackTheCharge() {
        when(metering.charge(member, Capability.CHECK)).thenReturn(charge);
        when(service.check(any(), any(), anyInt(), any())).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en")))
                .isInstanceOf(IllegalStateException.class);

        verify(metering).refund(charge);
    }

    @Test
    void aDensePdfThatPassesTheValidityGateIsCutToThePromptLimitInsteadOfRefused() throws IOException {
        when(metering.charge(member, Capability.CHECK)).thenReturn(charge);
        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Report(report()));
        MockMultipartFile file = new MockMultipartFile("cvFile", "cv.pdf", "application/pdf", densePdf());

        controller.checkMultipart(jwt, file, null, null, "en");

        ArgumentCaptor<String> cv = ArgumentCaptor.forClass(String.class);
        verify(service).check(cv.capture(), any(), eq(3), eq("en"));
        assertThat(cv.getValue()).hasSize(CvCheckService.MAX_CV_CHARS).contains("Education");
    }

    @Test
    void aRecommendationWithoutPostingsGivesBackItsCredits() {
        Charge jobsCharge = new Charge(member, Capability.JOBS, UUID.randomUUID(), LocalDate.of(2026, 11, 28));
        when(metering.charge(member, Capability.JOBS)).thenReturn(jobsCharge);
        ObjectNode empty = json.createObjectNode();
        empty.putArray("jobs");
        when(jobs.recommend(any(), any(), any(), any(), any())).thenReturn(new CvJobRecommendationService.Outcome.Found(empty));

        controller.recommendJobs(jwt, new CvCheckController.RecommendJobsRequest("Java Developer", null, List.of(), null, "en"));

        verify(metering).refundCredits(jobsCharge);
    }

    @Test
    void aRecommendationWithPostingsKeepsItsCharge() {
        Charge jobsCharge = new Charge(member, Capability.JOBS, UUID.randomUUID(), LocalDate.of(2026, 11, 28));
        when(metering.charge(member, Capability.JOBS)).thenReturn(jobsCharge);
        ObjectNode found = json.createObjectNode();
        found.putArray("jobs").addObject().put("title", "Java Developer");
        when(jobs.recommend(any(), any(), any(), any(), any())).thenReturn(new CvJobRecommendationService.Outcome.Found(found));

        controller.recommendJobs(jwt, new CvCheckController.RecommendJobsRequest("Java Developer", null, List.of(), null, "en"));

        verify(metering, never()).refundCredits(any());
        verify(metering, never()).refund(any());
        verify(metering).acquireMinute(member);
    }

    @Test
    void checkRejectsInvalidJdAndAcceptsValidJd() {
        assertThatThrownBy(() -> controller.check(jwt,
                new CvCheckController.CheckRequest(CV, "not a jd", "en")))
                .satisfies(e -> {
                    assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(status(e).getReason()).isEqualTo("cv-invalid-jd");
                });

        when(metering.charge(member, Capability.CHECK)).thenReturn(charge);
        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Report(report()));
        String validJd = "Looking for a Java Backend Developer with Spring Boot, PostgreSQL, and Docker.";
        assertThat(controller.check(jwt, new CvCheckController.CheckRequest(CV, validJd, "en")).getBody()
                .path("overallScore").asInt()).isEqualTo(80);
    }

    @Test
    void checkMultipartHandlesTextFallbackEmptyFileInvalidPdfAndBlankPdf() throws IOException {
        when(metering.charge(member, Capability.CHECK)).thenReturn(charge);
        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Report(report()));

        MockMultipartFile emptyFile = new MockMultipartFile("cvFile", "empty.pdf", "application/pdf", new byte[0]);
        controller.checkMultipart(jwt, emptyFile, CV, null, "en");
        verify(service).check(eq(CV.strip()), eq(null), eq(0), eq("en"));

        assertThatThrownBy(() -> controller.checkMultipart(jwt, null, "   ", null, "en"))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        MockMultipartFile badPdf = new MockMultipartFile("cvFile", "bad.pdf", "application/pdf", "not-a-pdf".getBytes());
        assertThatThrownBy(() -> controller.checkMultipart(jwt, badPdf, null, null, "en"))
                .satisfies(e -> {
                    assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(status(e).getReason()).isEqualTo("cv-file-invalid");
                });

        byte[] blankPdfBytes;
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            blankPdfBytes = out.toByteArray();
        }
        MockMultipartFile blankPdf = new MockMultipartFile("cvFile", "blank.pdf", "application/pdf", blankPdfBytes);
        assertThatThrownBy(() -> controller.checkMultipart(jwt, blankPdf, null, null, "en"))
                .satisfies(e -> {
                    assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(status(e).getReason()).isEqualTo("cv-not-a-cv");
                });
    }

    @Test
    void mapsAllServiceRefusalsAndHandlesRecommendJobsErrorsAndRefusals() {
        when(metering.charge(member, Capability.CHECK)).thenReturn(charge);

        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Refused(Refusal.NOT_A_CV, " "));
        assertThatThrownBy(() -> controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en")))
                .satisfies(e -> assertThat(status(e).getReason()).isEqualTo("cv-not-a-cv"));

        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Refused(Refusal.INVALID_JD));
        assertThatThrownBy(() -> controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en")))
                .satisfies(e -> assertThat(status(e).getReason()).isEqualTo("cv-invalid-jd"));

        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Refused(Refusal.INVALID_JD, "spam"));
        assertThatThrownBy(() -> controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en")))
                .satisfies(e -> assertThat(status(e).getReason()).isEqualTo("cv-invalid-jd: spam"));

        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Refused(Refusal.BLOCKED));
        assertThatThrownBy(() -> controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en")))
                .satisfies(e -> assertThat(status(e).getReason()).isEqualTo("cv-check-blocked"));

        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Refused(Refusal.BUSY));
        assertThatThrownBy(() -> controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "en")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        assertThatThrownBy(() -> controller.recommendJobs(jwt,
                new CvCheckController.RecommendJobsRequest("  ", null, null, null, "en")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> controller.recommendJobs(jwt,
                new CvCheckController.RecommendJobsRequest("r".repeat(201), null, null, null, "en")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        Charge jobsCharge = new Charge(member, Capability.JOBS, UUID.randomUUID(), LocalDate.of(2026, 11, 28));
        when(metering.charge(member, Capability.JOBS)).thenReturn(jobsCharge);
        when(jobs.recommend(any(), any(), any(), any(), any()))
                .thenReturn(new CvJobRecommendationService.Outcome.Refused(Refusal.BUSY));
        assertThatThrownBy(() -> controller.recommendJobs(jwt,
                new CvCheckController.RecommendJobsRequest("Java", "Middle", java.util.Arrays.asList("Java", " ", null), "HCM", "en")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(metering).refundCredits(jobsCharge);

        when(jobs.recommend(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("fail"));
        assertThatThrownBy(() -> controller.recommendJobs(jwt,
                new CvCheckController.RecommendJobsRequest("Java", null, null, null, "en")))
                .isInstanceOf(IllegalStateException.class);
        verify(metering).refund(jobsCharge);
    }

    @Test
    void translateReportTranslatesWithoutChargingCreditsAndValidatesPayload() {
        LocalDate day = LocalDate.of(2026, 11, 28);
        when(metering.acquireTranslateQuota(member)).thenReturn(day);
        ObjectNode original = report();
        ObjectNode translated = json.createObjectNode().put("overallScore", 80).put("lang", "en");
        when(service.translateReport(original, "en")).thenReturn(new Outcome.Report(translated));

        var result = controller.translateReport(jwt, new CvCheckController.TranslateReportRequest(original, "en"));

        assertThat(result).isEqualTo(translated);
        verify(metering).requireEnabled();
        verify(metering).acquireMinute(member);
        verify(metering).acquireTranslateQuota(member);
        verify(metering, never()).charge(any(), any());
        verify(metering, never()).refundTranslateQuota(any(), any());

        assertThatThrownBy(() -> controller.translateReport(jwt, new CvCheckController.TranslateReportRequest(null, "en")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        when(service.translateReport(original, "vi")).thenReturn(new Outcome.Refused(Refusal.BUSY));
        assertThatThrownBy(() -> controller.translateReport(jwt, new CvCheckController.TranslateReportRequest(original, "vi")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(metering).refundTranslateQuota(member, day);
    }

    @Test
    void translateReportRejectsMissingScoreOversizedReportAndInvalidLang() {
        ObjectNode withoutScore = json.createObjectNode().put("summary", "no score");
        assertThatThrownBy(() -> controller.translateReport(jwt,
                new CvCheckController.TranslateReportRequest(withoutScore, "en")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        ObjectNode oversized = report().put("padding", "a".repeat(70_000));
        assertThatThrownBy(() -> controller.translateReport(jwt,
                new CvCheckController.TranslateReportRequest(oversized, "en")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        for (String badLang : new String[] { null, "   ", "fr", "en; drop table" }) {
            assertThatThrownBy(() -> controller.translateReport(jwt,
                    new CvCheckController.TranslateReportRequest(report(), badLang)))
                    .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }

        verify(metering, never()).acquireTranslateQuota(any());
        verifyNoInteractions(service);

        LocalDate day = LocalDate.of(2026, 11, 28);
        when(metering.acquireTranslateQuota(member)).thenReturn(day);
        ObjectNode original = report();
        ObjectNode translated = json.createObjectNode().put("overallScore", 80);
        when(service.translateReport(original, "en")).thenReturn(new Outcome.Report(translated));
        assertThat(controller.translateReport(jwt,
                new CvCheckController.TranslateReportRequest(original, " EN "))).isEqualTo(translated);
        verify(service).translateReport(original, "en");
    }

    @Test
    void recordsCompletedAndFailedRunsWhenRecorderIsPresentAndSurvivesRecorderFailure() {
        var recorder = mock(com.flowcortex.cvcheck.api.CvCheckRunRecorder.class);
        var wiredController = new CvCheckController(service, jobs, metering, recorder);
        ObjectNode okReport = report();
        when(metering.charge(member, Capability.CHECK)).thenReturn(charge);
        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Report(okReport));

        var recorded = wiredController.check(jwt, new CvCheckController.CheckRequest(CV, null, "vi"));
        assertThat(recorded.getBody()).isEqualTo(okReport);
        assertThat(recorded.getHeaders().getFirst("X-Run-Id")).isEqualTo(charge.chargeId().toString());
        verify(recorder).recordCompleted(
                eq(charge.chargeId()), eq(member), eq("CV Checker"), eq("CV Checker"),
                eq(okReport.toString()), any(), any());

        var uploaded = wiredController.checkMultipart(jwt, null, CV, null, "vi");
        assertThat(uploaded.getHeaders().getFirst("X-Run-Id")).isEqualTo(charge.chargeId().toString());

        var withoutRecorder = controller.check(jwt, new CvCheckController.CheckRequest(CV, null, "vi"));
        assertThat(withoutRecorder.getBody()).isEqualTo(okReport);
        assertThat(withoutRecorder.getHeaders().getFirst("X-Run-Id")).isNull();

        doThrow(new RuntimeException("db hiccup"))
                .when(recorder).recordCompleted(any(), any(), any(), any(), any(), any(), any());
        var unrecorded = wiredController.check(jwt, new CvCheckController.CheckRequest(CV, null, "vi"));
        assertThat(unrecorded.getBody()).isEqualTo(okReport);
        assertThat(unrecorded.getHeaders().getFirst("X-Run-Id")).isNull();

        when(service.check(any(), any(), anyInt(), any())).thenReturn(new Outcome.Refused(Refusal.UNAVAILABLE));
        assertThatThrownBy(() -> wiredController.check(jwt, new CvCheckController.CheckRequest(CV, null, "vi")))
                .satisfies(e -> assertThat(status(e).getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
        verify(recorder).recordFailed(
                eq(charge.chargeId()), eq(member), eq("CV Checker"), eq("CV Checker"),
                eq("unavailable"), any(), any(), any());
    }

    private static byte[] densePdf() throws IOException {
        try (PDDocument document = new PDDocument()) {
            int line = 0;
            for (int pageNumber = 0; pageNumber < 3; pageNumber++) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 6);
                    stream.setLeading(7);
                    stream.newLineAtOffset(20, 820);
                    for (int i = 0; i < 100; i++, line++) {
                        stream.showText(line == 0 ? "Email: an@example.com Education Experience Skills Java Developer"
                                : "Built-reliable-services-for-customers-across-many-teams-number-" + line
                                        + "-with-strong-results-and-clear-ownership-of-delivery");
                        stream.newLine();
                    }
                    stream.endText();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }
}
