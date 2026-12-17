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

    private static JobPosting job(String id, String title, String location, String desc, float[] vec) {
        return new JobPosting("VietnamWorks", id, title, "Acme Corp", location, "", "Hybrid",
                List.of(), desc, "https://example.com/" + id, NOW, vec);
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
                List.of(unrelated, semanticHit), queryVec,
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
                List.of(noVec, withVec), new float[]{1f, 0f},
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
                List.of(hrJob, javaJob), null,
                "Java Backend Developer", "Senior", List.of("Java", "Spring Boot"), "Hanoi", 5);

        assertThat(ranked.getFirst().job().externalId()).isEqualTo("1");
        assertThat(ranked.getFirst().semanticScore()).isEqualTo(0.0);
        assertThat(CvRagRetriever.hasStrongSemanticMatches(ranked)).isFalse();
    }

    @Test
    void strongSemanticThresholdRequiresAtLeastThreeMatches() {
        float[] q = new float[]{1f, 0f};
        List<JobPosting> threeGood = List.of(
                job("1", "Role A", "Hanoi", "desc", new float[]{0.9f, 0.1f}),
                job("2", "Role B", "Hanoi", "desc", new float[]{0.85f, 0.2f}),
                job("3", "Role C", "Hanoi", "desc", new float[]{0.8f, 0.3f}));

        List<ScoredJob> ranked = CvRagRetriever.rank(threeGood, q, "Dev", "Middle", List.of(), "Hanoi", 5);
        assertThat(CvRagRetriever.hasStrongSemanticMatches(ranked)).isTrue();
    }
}
