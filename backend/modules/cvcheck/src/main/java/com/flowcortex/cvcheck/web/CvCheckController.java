package com.flowcortex.cvcheck.web;

import com.flowcortex.cvcheck.application.CvCheckMetering;
import com.flowcortex.cvcheck.application.CvCheckMetering.Capability;
import com.flowcortex.cvcheck.application.CvCheckService;
import com.flowcortex.cvcheck.application.CvCheckService.Outcome;
import com.flowcortex.cvcheck.application.CvJobRecommendationService;
import com.flowcortex.cvcheck.application.CvValidityGate;
import com.flowcortex.cvcheck.application.PdfTextExtractor;
import io.swagger.v3.oas.annotations.Operation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * Both endpoints are admitted (kill switch, per-minute budget), validated, and only then charged: a request refused
 * for its content costs the member nothing. A charged call that delivers nothing gives its credits back.
 */
@RestController
@RequestMapping("/api/v1/cv-check")
class CvCheckController {

    private final CvCheckService service;
    private final CvJobRecommendationService jobService;
    private final CvCheckMetering metering;

    CvCheckController(CvCheckService service, CvJobRecommendationService jobService, CvCheckMetering metering) {
        this.service = service;
        this.jobService = jobService;
        this.metering = metering;
    }

    record CheckRequest(String cvText, String jobDescription, String lang) {
    }

    record RecommendJobsRequest(String primaryRole, String seniority, List<String> topSkills, String location, String lang) {
    }

    record TranslateReportRequest(JsonNode report, String lang) {
    }

    @Operation(operationId = "checkCv")
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    JsonNode check(@AuthenticationPrincipal Jwt jwt, @RequestBody CheckRequest request) {
        UUID userId = admit(jwt);
        String cv = clean(request.cvText(), CvCheckService.MAX_CV_CHARS, "cvText", true, "cv-too-long");
        String jd = clean(request.jobDescription(), CvCheckService.MAX_JD_CHARS, "jobDescription", false, "jd-too-long");
        requireCv(cv, 0);
        requireJdIfPresent(jd);
        return evaluate(userId, cv, jd, 0, request.lang());
    }

    @Operation(operationId = "checkCvMultipart")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    JsonNode checkMultipart(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(value = "cvFile", required = false) MultipartFile cvFile,
            @RequestParam(value = "cvText", required = false) String cvText,
            @RequestParam(value = "jobDescription", required = false) String jobDescription,
            @RequestParam(value = "lang", required = false) String lang) {
        UUID userId = admit(jwt);
        String cv;
        int pageCount = 0;
        if (cvFile != null && !cvFile.isEmpty()) {
            try {
                PdfTextExtractor.ExtractedPdf extracted = PdfTextExtractor.extractWithMeta(cvFile.getBytes());
                cv = extracted.text();
                pageCount = extracted.pageCount();
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "cv-file-invalid");
            }
            if (cv.isBlank()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "cv-not-a-cv");
            }
            requireCv(cv, pageCount);
            cv = truncate(cv.strip(), CvCheckService.MAX_CV_CHARS);
        } else if (cvText != null && !cvText.isBlank()) {
            cv = clean(cvText, CvCheckService.MAX_CV_CHARS, "cvText", true, "cv-too-long");
            requireCv(cv, 0);
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "cvFile or cvText must be provided");
        }

        String cleanedJd = clean(jobDescription, CvCheckService.MAX_JD_CHARS, "jobDescription", false, "jd-too-long");
        requireJdIfPresent(cleanedJd);
        return evaluate(userId, cv, cleanedJd, pageCount, lang);
    }

    @Operation(operationId = "recommendJobsForCv")
    @PostMapping(value = "/jobs", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    JsonNode recommendJobs(@AuthenticationPrincipal Jwt jwt, @RequestBody RecommendJobsRequest request) {
        UUID userId = admit(jwt);
        String role = clean(request.primaryRole(), 200, "primaryRole", true);
        String seniority = clean(request.seniority(), 60, "seniority", false);
        String location = clean(request.location(), 120, "location", false);
        List<String> skills = request.topSkills() == null ? List.of() : request.topSkills().stream()
                .filter(s -> s != null && !s.isBlank())
                .map(s -> clean(s, 80, "topSkills", true))
                .limit(10)
                .toList();
        CvCheckMetering.Charge charge = metering.charge(userId, Capability.JOBS);
        CvJobRecommendationService.Outcome outcome;
        try {
            outcome = jobService.recommend(role, seniority, skills, location, request.lang());
        } catch (RuntimeException e) {
            metering.refund(charge);
            throw e;
        }
        return switch (outcome) {
            case CvJobRecommendationService.Outcome.Found ok -> {
                if (ok.payload().path("jobs").isEmpty()) {
                    metering.refundCredits(charge);
                }
                yield ok.payload();
            }
            case CvJobRecommendationService.Outcome.Refused refused -> {
                metering.refundCredits(charge);
                throw mapRefusal(refused.reason());
            }
        };
    }

    @Operation(operationId = "translateCvReport")
    @PostMapping(value = "/translate", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    JsonNode translateReport(@AuthenticationPrincipal Jwt jwt, @RequestBody TranslateReportRequest request) {
        UUID userId = admit(jwt);
        if (request == null || request.report() == null || !request.report().isObject()
                || !request.report().hasNonNull("overallScore")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "report must be a CV evaluation object containing overallScore");
        }
        String normalizedLang = normalizeTranslateLang(request.lang());
        int payloadBytes = request.report().toString().getBytes(StandardCharsets.UTF_8).length;
        if (payloadBytes > CvCheckService.MAX_TRANSLATE_REPORT_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "report-too-large: report must be at most " + CvCheckService.MAX_TRANSLATE_REPORT_BYTES + " bytes");
        }
        LocalDate quotaDay = metering.acquireTranslateQuota(userId);
        Outcome outcome;
        try {
            outcome = service.translateReport(request.report(), normalizedLang);
        } catch (RuntimeException e) {
            metering.refundTranslateQuota(userId, quotaDay);
            throw e;
        }
        return switch (outcome) {
            case Outcome.Report ok -> ok.report();
            case Outcome.Refused refused -> {
                if (refused.reason() == CvCheckService.Refusal.BUSY
                        || refused.reason() == CvCheckService.Refusal.UNAVAILABLE) {
                    metering.refundTranslateQuota(userId, quotaDay);
                }
                throw mapRefusal(refused.reason(), refused.detail());
            }
        };
    }

    private static String normalizeTranslateLang(String lang) {
        if (lang == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "lang must be 'en' or 'vi'");
        }
        String normalized = lang.strip().toLowerCase(Locale.ROOT);
        if (!"en".equals(normalized) && !"vi".equals(normalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "lang must be 'en' or 'vi'");
        }
        return normalized;
    }

    private UUID admit(Jwt jwt) {
        metering.requireEnabled();
        UUID userId = UUID.fromString(jwt.getSubject());
        metering.acquireMinute(userId);
        return userId;
    }

    private static void requireCv(String cv, int pageCount) {
        if (!CvValidityGate.looksLikeCv(cv, pageCount)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "cv-not-a-cv");
        }
    }

    private static void requireJdIfPresent(String jd) {
        if (jd != null && !jd.isBlank() && !CvValidityGate.looksLikeJd(jd)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "cv-invalid-jd");
        }
    }

    private JsonNode evaluate(UUID userId, String cv, String jd, int pageCount, String lang) {
        CvCheckMetering.Charge charge = metering.charge(userId, Capability.CHECK);
        Outcome outcome;
        try {
            outcome = service.check(cv, jd, pageCount, lang);
        } catch (RuntimeException e) {
            metering.refund(charge);
            throw e;
        }
        return switch (outcome) {
            case Outcome.Report ok -> ok.report();
            case Outcome.Refused refused -> {
                if (refused.reason() == CvCheckService.Refusal.BUSY
                        || refused.reason() == CvCheckService.Refusal.UNAVAILABLE) {
                    metering.refund(charge);
                } else {
                    metering.refundCredits(charge);
                }
                throw mapRefusal(refused.reason(), refused.detail());
            }
        };
    }

    private static ResponseStatusException mapRefusal(CvCheckService.Refusal reason) {
        return mapRefusal(reason, null);
    }

    private static ResponseStatusException mapRefusal(CvCheckService.Refusal reason, String detail) {
        return switch (reason) {
            case NOT_A_CV -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    detail == null || detail.isBlank() ? "cv-not-a-cv" : "cv-not-a-cv: " + detail);
            case INVALID_JD -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    detail == null || detail.isBlank() ? "cv-invalid-jd" : "cv-invalid-jd: " + detail);
            case BLOCKED -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "cv-check-blocked");
            case BUSY -> new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "cv-check-busy");
            case UNAVAILABLE -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, "cv-check-unavailable");
        };
    }

    private static String clean(String value, int max, String field, boolean required) {
        return clean(value, max, field, required, null);
    }

    private static String clean(String value, int max, String field, boolean required, String tooLongReason) {
        if (value == null || value.isBlank()) {
            if (required) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " must not be blank");
            }
            return null;
        }
        if (value.length() > max) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    (tooLongReason == null ? "" : tooLongReason + ": ") + field + " must be at most " + max + " characters");
        }
        return value.strip();
    }

    /** The first {@code max} characters, never ending inside a surrogate pair. */
    private static String truncate(String value, int max) {
        if (value.length() <= max) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max;
        return value.substring(0, end);
    }
}
