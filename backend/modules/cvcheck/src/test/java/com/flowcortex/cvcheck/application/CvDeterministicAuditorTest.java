package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.cvcheck.application.CvDeterministicAuditor.AuditResult;
import com.flowcortex.cvcheck.application.CvDeterministicAuditor.Status;
import org.junit.jupiter.api.Test;

class CvDeterministicAuditorTest {

    @Test
    void handlesNullAndBlankCvTextAndZeroPageCount() {
        AuditResult nullVi = CvDeterministicAuditor.audit(null, 0);
        assertThat(nullVi.wordCount()).isZero();
        assertThat(nullVi.metricCount()).isZero();
        assertThat(nullVi.statusOf("page_count")).isEqualTo(Status.PASS);
        assertThat(nullVi.statusOf("contact_info")).isEqualTo(Status.FAIL);
        assertThat(nullVi.statusOf("standard_sections")).isEqualTo(Status.FAIL);
        assertThat(nullVi.statusOf("quantified_metrics")).isEqualTo(Status.FAIL);
        assertThat(nullVi.statusOf("word_count")).isEqualTo(Status.FAIL);
        assertThat(nullVi.statusOf("action_verbs")).isEqualTo(Status.FAIL);
        assertThat(nullVi.statusOf("unknown_check")).isEqualTo(Status.PASS);

        AuditResult blankEn = CvDeterministicAuditor.audit("   ", -1, "en-US");
        assertThat(blankEn.wordCount()).isZero();
        assertThat(blankEn.checks().getFirst().code()).isEqualTo("page_count.plain_text");
        assertThat(blankEn.checks().getFirst().detail()).contains("Plain text");
    }

    @Test
    void evaluatesPageCountThresholdsInVietnameseAndEnglish() {
        assertThat(CvDeterministicAuditor.audit("text", 1, "vi").statusOf("page_count")).isEqualTo(Status.PASS);
        assertThat(CvDeterministicAuditor.audit("text", 2, "en").checks().getFirst().code())
                .isEqualTo("page_count.pass_multi");
        assertThat(CvDeterministicAuditor.audit("text", 2, "vi").checks().getFirst().detail())
                .contains("2 trang");

        AuditResult threeEn = CvDeterministicAuditor.audit("text", 3, "en");
        assertThat(threeEn.statusOf("page_count")).isEqualTo(Status.WARN);
        assertThat(threeEn.checks().getFirst().detail()).contains("3 pages");

        AuditResult threeVi = CvDeterministicAuditor.audit("text", 3, "vi");
        assertThat(threeVi.statusOf("page_count")).isEqualTo(Status.WARN);

        AuditResult fiveEn = CvDeterministicAuditor.audit("text", 5, "en");
        assertThat(fiveEn.statusOf("page_count")).isEqualTo(Status.FAIL);
        assertThat(fiveEn.checks().getFirst().detail()).contains("5 pages");
    }

    @Test
    void evaluatesContactInfoAndStandardSections() {
        AuditResult warnContactVi = CvDeterministicAuditor.audit("Email: a@b.com Phone: 0912345678", 1, "vi");
        assertThat(warnContactVi.statusOf("contact_info")).isEqualTo(Status.WARN);

        AuditResult warnContactEn = CvDeterministicAuditor.audit("Email: a@b.com Phone: 0912345678", 1, "en");
        assertThat(warnContactEn.statusOf("contact_info")).isEqualTo(Status.WARN);

        AuditResult emailOnly = CvDeterministicAuditor.audit("Email: a@b.com", 1, "en");
        assertThat(emailOnly.statusOf("contact_info")).isEqualTo(Status.FAIL);

        AuditResult twoSectionsEn = CvDeterministicAuditor.audit("Experience and Education", 1, "en");
        assertThat(twoSectionsEn.statusOf("standard_sections")).isEqualTo(Status.WARN);

        AuditResult twoSectionsVi = CvDeterministicAuditor.audit("Kinh nghiệm và Kỹ năng", 1, "vi");
        assertThat(twoSectionsVi.statusOf("standard_sections")).isEqualTo(Status.WARN);

        AuditResult oneSectionEn = CvDeterministicAuditor.audit("Skills only", 1, "en");
        assertThat(oneSectionEn.statusOf("standard_sections")).isEqualTo(Status.FAIL);
    }

    @Test
    void evaluatesQuantifiedMetricsWordCountAndActionVerbs() {
        String warnMetricsText = "Increased throughput by 20% and reduced latency.";
        assertThat(CvDeterministicAuditor.audit(warnMetricsText, 1, "en").statusOf("quantified_metrics"))
                .isEqualTo(Status.WARN);
        assertThat(CvDeterministicAuditor.audit(warnMetricsText, 1, "vi").statusOf("quantified_metrics"))
                .isEqualTo(Status.WARN);

        String mediumWords = "word ".repeat(160);
        assertThat(CvDeterministicAuditor.audit(mediumWords, 1, "en").statusOf("word_count")).isEqualTo(Status.WARN);
        assertThat(CvDeterministicAuditor.audit(mediumWords, 1, "vi").statusOf("word_count")).isEqualTo(Status.WARN);

        String slightlyLongWords = "word ".repeat(950);
        assertThat(CvDeterministicAuditor.audit(slightlyLongWords, 1, "en").statusOf("word_count"))
                .isEqualTo(Status.WARN);

        String tooLongWords = "word ".repeat(1250);
        assertThat(CvDeterministicAuditor.audit(tooLongWords, 1, "en").statusOf("word_count"))
                .isEqualTo(Status.FAIL);

        String passiveWithActiveEn = "Built APIs and responsible for deployments.";
        AuditResult passiveEn = CvDeterministicAuditor.audit(passiveWithActiveEn, 1, "en");
        assertThat(passiveEn.statusOf("action_verbs")).isEqualTo(Status.WARN);
        assertThat(passiveEn.checks().stream().filter(c -> c.id().equals("action_verbs")).findFirst().orElseThrow()
                .code()).isEqualTo("action_verbs.warn_passive");

        AuditResult passiveVi = CvDeterministicAuditor.audit("Xây dựng API và chịu trách nhiệm triển khai.", 1, "vi");
        assertThat(passiveVi.statusOf("action_verbs")).isEqualTo(Status.WARN);

        AuditResult fewActiveEn = CvDeterministicAuditor.audit("Built REST APIs.", 1, "en");
        assertThat(fewActiveEn.statusOf("action_verbs")).isEqualTo(Status.WARN);
        assertThat(fewActiveEn.checks().stream().filter(c -> c.id().equals("action_verbs")).findFirst().orElseThrow()
                .code()).isEqualTo("action_verbs.warn_few");

        AuditResult fewActiveVi = CvDeterministicAuditor.audit("Xây dựng API.", 1, "vi");
        assertThat(fewActiveVi.statusOf("action_verbs")).isEqualTo(Status.WARN);
    }
}
