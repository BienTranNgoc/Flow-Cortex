package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.flowcortex.cvcheck.application.CvRagRetriever.ScoredJob;
import com.flowcortex.cvcheck.infrastructure.JobPosting;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CvRagRetrieverTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    /** The configured embedding model; the postings' vectors below are tagged with it unless a test says not. */
    private static final String MODEL = "ollama/bge-m3";

    private static final double DEFAULT_THRESHOLD = CvRagRetriever.SEMANTIC_MATCH_THRESHOLD;

    private static JobPosting job(String id, String title, String location, String desc, float[] vec) {
        return job(id, title, location, desc, vec, MODEL);
    }

    private static JobPosting job(String id, String title, String location, String desc, float[] vec, String model) {
        return new JobPosting("VietnamWorks", id, title, "Acme Corp", location, "", "Hybrid",
                List.of(), desc, "https://example.com/" + id, NOW, vec, vec == null ? null : model);
    }

    @Test
    void cosineSimilarityHandlesIdenticalOrthogonalAndInvalidVectors() {
        assertThat(CvRagRetriever.cosineSimilarity(new float[]{1f, 0f, 0f}, new float[]{1f, 0f, 0f}))
                .isCloseTo(1.0, within(1e-6));
        assertThat(CvRagRetriever.cosineSimilarity(new float[]{1f, 0f}, new float[]{0f, 1f}))
                .isCloseTo(0.0, within(1e-6));
        assertThat(CvRagRetriever.cosineSimilarity(null, new float[]{1f})).isEqualTo(0.0);
        assertThat(CvRagRetriever.cosineSimilarity(new float[]{1f, 2f}, new float[]{1f})).isEqualTo(0.0);
        assertThat(CvRagRetriever.cosineSimilarity(new float[]{0f, 0f}, new float[]{1f, 0f})).isEqualTo(0.0);
    }

    @Test
    void hybridRankPrefersSemanticallyAlignedBilingualJobOverUnrelatedRole() {
        float[] queryVec = new float[]{0.95f, 0.30f, 0.0f};
        JobPosting semanticHit = job("1", "Kỹ sư phần mềm Spring Boot", "Ho Chi Minh City, Vietnam",
                "Tối ưu truy vấn cơ sở dữ liệu PostgreSQL và microservices", new float[]{0.94f, 0.32f, 0.0f});
        JobPosting unrelated = job("2", "Graphic Designer", "Ho Chi Minh City, Vietnam",
                "Photoshop Illustrator branding", new float[]{0.0f, 0.0f, 1.0f});

        List<ScoredJob> ranked = CvRagRetriever.rank(
                List.of(unrelated, semanticHit), queryVec, MODEL,
                "Backend Java Developer", "Middle", List.of("Java", "PostgreSQL"), "Ho Chi Minh City", 5);

        assertThat(ranked).hasSize(2);
        assertThat(ranked.getFirst().job().externalId()).isEqualTo("1");
        assertThat(ranked.getFirst().semanticScore()).isGreaterThan(0.95);
    }

    @Test
    void deduplicatesPostingsKeepingOneWithEmbedding() {
        JobPosting noVec = job("dup-1", "Java Engineer", "Hanoi", "Spring Boot", null);
        JobPosting withVec = job("dup-1", "Java Engineer", "Hanoi", "Spring Boot", new float[]{1f, 0f});

        List<ScoredJob> ranked = CvRagRetriever.rank(
                List.of(noVec, withVec), new float[]{1f, 0f}, MODEL,
                "Java Engineer", "Middle", List.of("Java"), "Hanoi", 5);

        assertThat(ranked).hasSize(1);
        assertThat(ranked.getFirst().semanticScore()).isCloseTo(1.0, within(1e-6));
    }

    @Test
    void fallsBackToLexicalRankingWhenQueryEmbeddingIsMissing() {
        JobPosting javaJob = job("1", "Senior Java Backend Developer", "Hanoi, Vietnam",
                "Java Spring Boot Redis PostgreSQL", null);
        JobPosting hrJob = job("2", "HR Recruiter", "Hanoi, Vietnam", "Hiring and onboarding", null);

        List<ScoredJob> ranked = CvRagRetriever.rank(
                List.of(hrJob, javaJob), null, MODEL,
                "Java Backend Developer", "Senior", List.of("Java", "Spring Boot"), "Hanoi", 5);

        assertThat(ranked.getFirst().job().externalId()).isEqualTo("1");
        assertThat(ranked.getFirst().semanticScore()).isEqualTo(0.0);
        assertThat(CvRagRetriever.hasStrongSemanticMatches(ranked, DEFAULT_THRESHOLD)).isFalse();
    }

    @Test
    void strongSemanticThresholdRequiresAtLeastThreeMatches() {
        float[] q = new float[]{1f, 0f};
        List<JobPosting> threeGood = List.of(
                job("1", "Role A", "Hanoi", "desc", new float[]{0.9f, 0.1f}),
                job("2", "Role B", "Hanoi", "desc", new float[]{0.85f, 0.2f}),
                job("3", "Role C", "Hanoi", "desc", new float[]{0.8f, 0.3f}));

        List<ScoredJob> ranked = CvRagRetriever.rank(threeGood, q, MODEL, "Dev", "Middle", List.of(), "Hanoi", 5);
        assertThat(CvRagRetriever.hasStrongSemanticMatches(ranked, DEFAULT_THRESHOLD)).isTrue();
    }

    @Test
    void aPostingTaggedWithAnotherModelIsRankedAsAPostingWithoutAVector() {
        float[] q = new float[]{1f, 0f};
        JobPosting otherModel = job("1", "Java Engineer", "Hanoi", "Spring Boot", new float[]{1f, 0f},
                "gemini-embedding-001");
        JobPosting untagged = job("2", "Java Engineer", "Hanoi", "Spring Boot", new float[]{1f, 0f}, null);
        JobPosting noVector = job("3", "Java Engineer", "Hanoi", "Spring Boot", null);

        List<ScoredJob> ranked = CvRagRetriever.rank(List.of(otherModel, untagged, noVector), q, MODEL,
                "Java Engineer", "Middle", List.of("Java"), "Hanoi", 5);

        ScoredJob lexicalOnly = ranked.stream().filter(s -> s.job().externalId().equals("3")).findFirst()
                .orElseThrow();
        assertThat(ranked).hasSize(3).allSatisfy(s -> {
            assertThat(s.semanticScore()).isEqualTo(0.0);
            assertThat(s.hybridScore()).isEqualTo(lexicalOnly.hybridScore());
        });
    }

    @Test
    void aConfiguredThresholdOfHalfMakesAScoreOfFiftyFiveStrongWhileTheDefaultDoesNot() {
        float[] q = new float[]{1f, 0f};
        float[] at055 = new float[]{0.55f, (float) Math.sqrt(1 - 0.55 * 0.55)};
        List<JobPosting> three = List.of(
                job("1", "Role A", "Hanoi", "desc", at055),
                job("2", "Role B", "Hanoi", "desc", at055),
                job("3", "Role C", "Hanoi", "desc", at055));

        List<ScoredJob> ranked = CvRagRetriever.rank(three, q, MODEL, "Dev", "Middle", List.of(), "Hanoi", 5);

        assertThat(ranked).allSatisfy(s -> assertThat(s.semanticScore()).isCloseTo(0.55, within(1e-4)));
        assertThat(CvRagRetriever.hasStrongSemanticMatches(ranked, 0.5)).isTrue();
        assertThat(CvRagRetriever.hasStrongSemanticMatches(ranked, DEFAULT_THRESHOLD)).isFalse();
        assertThat(DEFAULT_THRESHOLD).isEqualTo(0.65);
    }

    @Test
    void cosineSimilarityCoversNullEmptyAndZeroNormEdgeCases() {
        assertThat(CvRagRetriever.cosineSimilarity(new float[]{1f}, null)).isEqualTo(0.0);
        assertThat(CvRagRetriever.cosineSimilarity(new float[]{}, new float[]{})).isEqualTo(0.0);
        assertThat(CvRagRetriever.cosineSimilarity(new float[]{1f, 0f}, new float[]{0f, 0f})).isEqualTo(0.0);
    }

    @Test
    void jobDocumentTextAndCandidateQueryTextHandleBlankAndLongFields() {
        JobPosting minimal = new JobPosting("Src", "m1", "Backend Dev", "", "", "", "",
                List.of(), "", "https://example.com/m1", NOW, null);
        assertThat(CvRagRetriever.jobDocumentText(minimal)).isEqualTo("Backend Dev");

        String longDesc = "x".repeat(1600);
        JobPosting full = new JobPosting("Src", "f1", "Backend Dev", "Flow", "Hanoi", "2000$", "Remote",
                List.of("Java", "SQL"), longDesc, "https://example.com/f1", NOW, null);
        String doc = CvRagRetriever.jobDocumentText(full);
        assertThat(doc).contains("Backend Dev at Flow", "Location: Hanoi", "Mode: Remote", "Skills: Java, SQL");
        assertThat(doc.length()).isLessThan(1650);

        assertThat(CvRagRetriever.candidateQueryText("Backend", null, null, null)).isEqualTo("Role: Backend");
        assertThat(CvRagRetriever.candidateQueryText("Backend", "  ", List.of(), "  ")).isEqualTo("Role: Backend");
        assertThat(CvRagRetriever.candidateQueryText("Backend", "Senior", List.of("Java"), "HCMC"))
                .isEqualTo("Role: Backend | Seniority: Senior | Skills: Java | Location: HCMC");
    }

    @Test
    void rankHandlesBlankInputsDuplicateWithExistingVectorAndEmptyQueryVector() {
        JobPosting withVec = job("dup-2", "Java Engineer", "Hanoi", "Spring Boot", new float[]{1f, 0f});
        JobPosting laterNoVec = job("dup-2", "Java Engineer", "Hanoi", "Spring Boot", null);
        JobPosting descOnlyMatch = job("desc-1", "Software Specialist", "Danang",
                "Uses java and postgresql daily", new float[]{0.8f, 0.2f});

        List<ScoredJob> ranked = CvRagRetriever.rank(
                List.of(withVec, laterNoVec, descOnlyMatch), new float[]{}, MODEL,
                "", null, List.of("Java"), "", 5);

        assertThat(ranked).hasSize(2);
        assertThat(ranked.getFirst().semanticScore()).isEqualTo(0.0);
        assertThat(CvRagRetriever.hasStrongSemanticMatches(ranked, DEFAULT_THRESHOLD)).isFalse();

        List<ScoredJob> withQuery = CvRagRetriever.rank(
                List.of(withVec, laterNoVec, descOnlyMatch), new float[]{1f, 0f}, MODEL,
                "Java a", "", List.of("Java"), null, 5);
        assertThat(withQuery).hasSize(2);
        assertThat(withQuery.getFirst().semanticScore()).isCloseTo(1.0, within(1e-6));
    }
}
