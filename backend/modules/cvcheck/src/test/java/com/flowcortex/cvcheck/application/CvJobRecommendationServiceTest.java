package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.cvcheck.application.CvJobRecommendationService.Outcome;
import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository;
import com.flowcortex.cvcheck.infrastructure.JobPosting;
import com.flowcortex.llm.api.LlmEmbeddingClient;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmSpeechResult;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class CvJobRecommendationServiceTest {

    private static final Instant SYNCED_AT = Instant.now().minus(Duration.ofHours(2));

    /** The model key the stub embedding clients report; stored vectors count only when tagged with it. */
    private static final String TEST_MODEL = "test-embedding";

    private static final List<JobPosting> VN_POSTINGS = List.of(
            new JobPosting("VietnamWorks", "vn-1", "Java Backend Developer", "VNG", "Ho Chi Minh City, Vietnam",
                    "$1,500 - $2,500", "Hybrid", List.of("Java", "Spring Boot"), "Spring Boot microservices in HCMC",
                    "https://www.vietnamworks.com/job/vn-1", SYNCED_AT),
            new JobPosting("TopCV", "vn-2", "Software Engineer Intern", "FPT Software", "Hanoi, Vietnam",
                    "8-12 triệu VND", "Onsite", List.of("Java", "SQL"), "Thực tập sinh kỹ sư phần mềm",
                    "https://www.topcv.vn/viec-lam/vn-2", SYNCED_AT));

    private static LlmSlots slots(LlmJsonResult result, AtomicInteger calls) {
        return slots(result, calls, new ArrayList<>());
    }

    private static LlmSlots slots(LlmJsonResult result, AtomicInteger calls, List<String> prompts) {
        return new LlmSlots() {
            @Override
            public LlmJsonResult generateJson(LlmSlotRequest request) {
                calls.incrementAndGet();
                prompts.add(request.userText());
                assertThat(request.slot()).isEqualTo(CvJobRecommendationService.RANK_SLOT);
                return result;
            }

            @Override
            public LlmSpeechResult speak(String slot, String text, String voice) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Duration jsonWorstCase(String slot) {
                return Duration.ZERO;
            }

            @Override
            public Duration speechWorstCase(String slot) {
                return Duration.ZERO;
            }

            @Override
            public boolean canServe(String slot) {
                return true;
            }

            @Override
            public boolean canSpeak(String slot) {
                return true;
            }
        };
    }

    @Test
    void sharesTheRolePostingsButRanksAndPersonalisesPerRequest() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(syncJob.providerConfigured()).thenReturn(true);
        when(repo.findFreshByRoleKey(eq("java backend developer"), any(), anyInt())).thenReturn(VN_POSTINGS);
        when(repo.lastSyncedAtForRole("java backend developer")).thenReturn(Optional.of(SYNCED_AT));

        AtomicInteger llmCalls = new AtomicInteger();
        List<String> prompts = new ArrayList<>();
        LlmSlots llm = slots(new LlmJsonResult.Answered("""
                {"picks":[{"index":0,"matchScore":92,"matchedSkills":["Java"],"summary":"Fits."}]}
                """, "gemini-3.5-flash-lite", 10, 20), llmCalls, prompts);
        CvJobRecommendationService service = new CvJobRecommendationService(llm, repo, syncJob);

        Outcome first = service.recommend("Java Backend Developer", "Middle", List.of("Spring Boot", "Java"), "TP.HCM");
        Outcome second = service.recommend("Java Backend Developer", "Junior", List.of("Python"), "Hà Nội");

        verify(syncJob, never()).fetchAndStoreForRole(any(), any(), any());
        verify(repo, times(1)).findFreshByRoleKey(any(), any(), anyInt());
        assertThat(llmCalls.get()).isEqualTo(2);
        assertThat(prompts.get(0)).contains("Middle", "Spring Boot, Java", "TP.HCM");
        assertThat(prompts.get(1)).contains("Junior", "Python", "Hà Nội")
                .doesNotContain("Middle", "TP.HCM");

        JsonNode firstPayload = ((Outcome.Found) first).payload();
        JsonNode secondPayload = ((Outcome.Found) second).payload();
        assertThat(firstPayload.path("jobs")).hasSize(1);
        assertThat(firstPayload.path("jobs").get(0).path("company").asString()).isEqualTo("VNG");
        assertThat(secondPayload.path("cached").asBoolean()).isTrue();
        assertThat(firstPayload.path("searchLinks").toString()).contains("Spring+Boot").doesNotContain("Python");
        assertThat(secondPayload.path("searchLinks").toString()).contains("Python").doesNotContain("Spring");
    }

    @Test
    void sendsTheModelNoContactDetailFromTheProfile() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(VN_POSTINGS);
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.of(SYNCED_AT));
        List<String> prompts = new ArrayList<>();
        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Answered("{}", "m", 1, 1), new AtomicInteger(), prompts), repo, syncJob);

        service.recommend("Java Developer", "Middle", List.of("Java", "an@example.com"), "0912345678");

        assertThat(prompts).singleElement().satisfies(prompt -> assertThat(prompt)
                .contains("[EMAIL_REDACTED]", "[PHONE_REDACTED]")
                .doesNotContain("an@example.com", "0912345678"));
    }

    @Test
    void fetchesOnDemandWhenRoleNotInDbAndFallsBackWhenLlmFails() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(syncJob.providerConfigured()).thenReturn(true);
        when(repo.findFreshByRoleKey(eq("software engineer intern"), any(), anyInt())).thenReturn(List.of());
        when(repo.lastSyncedAtForRole("software engineer intern")).thenReturn(Optional.empty());
        when(syncJob.fetchAndStoreForRole("software engineer intern", "Software Engineer Intern", "Ho Chi Minh City"))
                .thenReturn(VN_POSTINGS);

        AtomicInteger llmCalls = new AtomicInteger();
        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.QUOTA_EXCEEDED), llmCalls),
                repo, syncJob);

        Outcome outcome = service.recommend("Software Engineer Intern", "Intern", List.of("Java"), "Ho Chi Minh City");

        verify(syncJob).fetchAndStoreForRole("software engineer intern", "Software Engineer Intern", "Ho Chi Minh City");
        JsonNode payload = ((Outcome.Found) outcome).payload();
        assertThat(payload.path("cached").asBoolean()).isFalse();
        assertThat(payload.path("jobs")).hasSize(2);
    }

    @Test
    void returnsUnconfiguredFlagAndVietnamBoardLinksWhenNoApiKey() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(syncJob.providerConfigured()).thenReturn(false);
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(List.of());
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.empty());
        when(syncJob.fetchAndStoreForRole(any(), any(), any())).thenReturn(List.of());

        AtomicInteger llmCalls = new AtomicInteger();
        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Answered("{}", "m", 1, 1), llmCalls), repo, syncJob);

        Outcome outcome = service.recommend("Software Engineer Intern", "Intern", List.of("React"), "TP.HCM");
        JsonNode payload = ((Outcome.Found) outcome).payload();
        assertThat(payload.path("configured").asBoolean()).isFalse();
        assertThat(payload.path("jobs")).isEmpty();
        assertThat(payload.path("searchLinks")).hasSize(4);
    }

    @Test
    void retrievesAcrossDifferentRoleKeysViaHybridRagWithoutCallingExternalFeed() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(syncJob.providerConfigured()).thenReturn(true);

        float[] javaVec = new float[]{0.95f, 0.30f, 0.0f};
        List<JobPosting> embeddedPool = List.of(
                new JobPosting("VietnamWorks", "r-1", "Kỹ sư Spring Boot", "VNG", "HCMC",
                        "$2,000", "Hybrid", List.of("Java"), "Spring Boot", "https://ex/1", SYNCED_AT, javaVec,
                        TEST_MODEL),
                new JobPosting("TopCV", "r-2", "Backend Engineer (Java)", "FPT", "HCMC",
                        "$1,800", "Onsite", List.of("Java"), "Microservices", "https://ex/2", SYNCED_AT,
                        new float[]{0.92f, 0.35f, 0.0f}, TEST_MODEL),
                new JobPosting("ITviec", "r-3", "Software Engineer - JVM", "Momo", "HCMC",
                        "$2,200", "Hybrid", List.of("Spring"), "Payment API", "https://ex/3", SYNCED_AT,
                        new float[]{0.90f, 0.40f, 0.0f}, TEST_MODEL));
        when(repo.findAllFresh(any(), anyInt())).thenReturn(embeddedPool);
        when(repo.lastSyncedAtAny()).thenReturn(Optional.of(SYNCED_AT));

        LlmEmbeddingClient embeddingClient = new LlmEmbeddingClient() {
            @Override
            public Optional<float[]> embed(String text, String taskType) {
                return Optional.of(javaVec);
            }

            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public String model() {
                return TEST_MODEL;
            }
        };

        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.QUOTA_EXCEEDED), new AtomicInteger()),
                repo, syncJob, embeddingClient);

        Outcome outcome = service.recommend("Senior Java Developer", "Senior", List.of("Java", "Spring"), "HCMC");

        verify(syncJob, never()).fetchAndStoreForRole(any(), any(), any());
        JsonNode payload = ((Outcome.Found) outcome).payload();
        assertThat(payload.path("cached").asBoolean()).isTrue();
        assertThat(payload.path("jobs")).hasSize(3);
    }

    @Test
    void masksPiiInsideSkillsBeforeEmbeddingCandidate() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(VN_POSTINGS);
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.of(SYNCED_AT));

        List<String> embeddedTexts = new ArrayList<>();
        LlmEmbeddingClient embeddingClient = new LlmEmbeddingClient() {
            @Override
            public Optional<float[]> embed(String text, String taskType) {
                embeddedTexts.add(text);
                return Optional.empty();
            }

            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public String model() {
                return TEST_MODEL;
            }
        };

        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.QUOTA_EXCEEDED), new AtomicInteger()),
                repo, syncJob, embeddingClient);

        service.recommend("Java Developer", "Middle", List.of("Java", "an@example.com", "0912345678"), "HCMC");

        assertThat(embeddedTexts).singleElement().satisfies(text -> assertThat(text)
                .contains("[EMAIL_REDACTED]", "[PHONE_REDACTED]")
                .doesNotContain("an@example.com", "0912345678"));
    }

    @Test
    void cachesAllFreshPoolAcrossRepeatedRagCalls() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(syncJob.providerConfigured()).thenReturn(true);

        float[] javaVec = new float[]{0.95f, 0.30f, 0.0f};
        List<JobPosting> embeddedPool = List.of(
                new JobPosting("VietnamWorks", "r-1", "Kỹ sư Spring Boot", "VNG", "HCMC",
                        "$2,000", "Hybrid", List.of("Java"), "Spring Boot", "https://ex/1", SYNCED_AT, javaVec,
                        TEST_MODEL),
                new JobPosting("TopCV", "r-2", "Backend Engineer (Java)", "FPT", "HCMC",
                        "$1,800", "Onsite", List.of("Java"), "Microservices", "https://ex/2", SYNCED_AT,
                        new float[]{0.92f, 0.35f, 0.0f}, TEST_MODEL),
                new JobPosting("ITviec", "r-3", "Software Engineer - JVM", "Momo", "HCMC",
                        "$2,200", "Hybrid", List.of("Spring"), "Payment API", "https://ex/3", SYNCED_AT,
                        new float[]{0.90f, 0.40f, 0.0f}, TEST_MODEL));
        when(repo.findAllFresh(any(), anyInt())).thenReturn(embeddedPool);
        when(repo.lastSyncedAtAny()).thenReturn(Optional.of(SYNCED_AT));

        LlmEmbeddingClient embeddingClient = new LlmEmbeddingClient() {
            @Override
            public Optional<float[]> embed(String text, String taskType) {
                return Optional.of(javaVec);
            }

            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public String model() {
                return TEST_MODEL;
            }
        };

        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.QUOTA_EXCEEDED), new AtomicInteger()),
                repo, syncJob, embeddingClient);

        service.recommend("Senior Java Developer", "Senior", List.of("Java"), "HCMC");
        service.recommend("Java Backend Engineer", "Middle", List.of("Spring"), "HCMC");

        verify(repo, times(1)).findAllFresh(any(), anyInt());
        verify(repo, times(1)).lastSyncedAtAny();
    }

    @Test
    void evictsAllFreshPoolCacheWhenSyncJobFetchesNewPostings() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(syncJob.providerConfigured()).thenReturn(true);

        float[] queryVec = new float[]{1.0f, 0.0f, 0.0f};
        JobPosting unrelated = new JobPosting("TopCV", "u-1", "Graphic Designer", "Studio", "Hanoi",
                "", "", List.of("Figma"), "UI", "https://ex/u1", SYNCED_AT, new float[]{0.0f, 1.0f, 0.0f},
                TEST_MODEL);
        List<JobPosting> strongPool = List.of(
                new JobPosting("VietnamWorks", "r-1", "Java Engineer", "VNG", "HCMC",
                        "", "", List.of("Java"), "Spring", "https://ex/1", SYNCED_AT, queryVec, TEST_MODEL),
                new JobPosting("TopCV", "r-2", "Backend Java", "FPT", "HCMC",
                        "", "", List.of("Java"), "API", "https://ex/2", SYNCED_AT, queryVec, TEST_MODEL),
                new JobPosting("ITviec", "r-3", "JVM Engineer", "Momo", "HCMC",
                        "", "", List.of("Java"), "Payments", "https://ex/3", SYNCED_AT, queryVec, TEST_MODEL));

        when(repo.findAllFresh(any(), anyInt())).thenReturn(List.of(unrelated), strongPool);
        when(repo.lastSyncedAtAny()).thenReturn(Optional.of(SYNCED_AT));
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(List.of());
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.empty());
        when(syncJob.fetchAndStoreForRole(eq("java developer"), any(), any())).thenReturn(strongPool);

        LlmEmbeddingClient embeddingClient = new LlmEmbeddingClient() {
            @Override
            public Optional<float[]> embed(String text, String taskType) {
                return Optional.of(queryVec);
            }

            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public String model() {
                return TEST_MODEL;
            }
        };

        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.QUOTA_EXCEEDED), new AtomicInteger()),
                repo, syncJob, embeddingClient);

        service.recommend("Java Developer", "Senior", List.of("Java"), "HCMC");
        service.recommend("JVM Engineer", "Senior", List.of("Java"), "HCMC");

        verify(syncJob, times(1)).fetchAndStoreForRole(eq("java developer"), any(), any());
        verify(repo, times(2)).findAllFresh(any(), anyInt());
    }

    @Test
    void handlesLlmRankingEdgeCasesBlankMetadataAndEnglishFallback() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(syncJob.providerConfigured()).thenReturn(true);

        String longDesc = "d".repeat(250);
        List<JobPosting> pool = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            pool.add(new JobPosting("TopCV", "id-" + i, "Role " + i, "Co " + i, "HCMC",
                    i == 0 ? "" : "$1000", i == 0 ? "" : "Remote",
                    List.of("Java"), i == 0 ? "" : longDesc, "https://ex/" + i, SYNCED_AT));
        }
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(pool);
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.of(SYNCED_AT));

        String picksJson = """
                {
                  "picks": [
                    {"index": -1, "matchScore": 90, "matchedSkills": ["Java"], "summary": "bad"},
                    {"index": 99, "matchScore": 90, "matchedSkills": ["Java"], "summary": "bad"},
                    {"index": 0, "matchScore": 150, "matchedSkills": ["Java", "", 123], "summary": "ok"},
                    {"index": 0, "matchScore": 80, "matchedSkills": ["Java"], "summary": "dup"},
                    {"index": 1, "matchScore": 85, "matchedSkills": ["Java"], "summary": "ok"},
                    {"index": 2, "matchScore": 84, "matchedSkills": ["Java"], "summary": "ok"},
                    {"index": 3, "matchScore": 83, "matchedSkills": ["Java"], "summary": "ok"},
                    {"index": 4, "matchScore": 82, "matchedSkills": ["Java"], "summary": "ok"},
                    {"index": 5, "matchScore": 81, "matchedSkills": ["Java"], "summary": "ok"},
                    {"index": 6, "matchScore": 80, "matchedSkills": ["Java"], "summary": "over-limit"}
                  ]
                }
                """;
        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Answered(picksJson, "m", 1, 1), new AtomicInteger()), repo, syncJob);

        Outcome ranked = service.recommend("日本語", null, null, null, "en");
        JsonNode rankedPayload = ((Outcome.Found) ranked).payload();
        assertThat(rankedPayload.path("jobs")).hasSize(6);
        assertThat(rankedPayload.path("jobs").get(0).path("matchScore").asInt()).isEqualTo(100);
        assertThat(rankedPayload.path("jobs").get(0).path("matchedSkills")).hasSize(1);
        assertThat(rankedPayload.path("searchLinks").get(0).path("url").asString()).contains("%E6%97%A5");

        CvJobRecommendationService invalidJsonService = new CvJobRecommendationService(
                slots(new LlmJsonResult.Answered("not-json", "m", 1, 1), new AtomicInteger()), repo, syncJob);
        JsonNode enFallback = ((Outcome.Found) invalidJsonService.recommend("Backend", " ", List.of(), " ", "en")).payload();
        assertThat(enFallback.path("jobs").get(0).path("summary").asString()).contains("Role 0 at Co 0");
        assertThat(enFallback.path("jobs").get(1).path("summary").asString()).endsWith("...");

        CvJobRecommendationService emptyPicksService = new CvJobRecommendationService(
                slots(new LlmJsonResult.Answered("{\"picks\":[]}", "m", 1, 1), new AtomicInteger()), repo, syncJob);
        JsonNode viFallback = ((Outcome.Found) emptyPicksService.recommend("Backend", "Middle", List.of(), "VN", "vi")).payload();
        assertThat(viFallback.path("jobs").get(0).path("summary").asString()).contains("Vị trí Role 0 tại Co 0");

        CvJobRecommendationService outOfBoundsOnlyService = new CvJobRecommendationService(
                slots(new LlmJsonResult.Answered("{\"picks\":[{\"index\":99}]}", "m", 1, 1), new AtomicInteger()), repo, syncJob);
        assertThat(((Outcome.Found) outOfBoundsOnlyService.recommend("Backend", "Middle", List.of(), "VN", "vi")).payload()
                .path("jobs")).hasSize(6);
    }

    @Test
    void evictsCacheWhenMaxEntriesReachedAndHandlesEmptyAllFreshPool() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(repo.findAllFresh(any(), anyInt())).thenReturn(List.of());
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(VN_POSTINGS);
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.of(SYNCED_AT));

        LlmEmbeddingClient embeddingClient = new LlmEmbeddingClient() {
            @Override
            public Optional<float[]> embed(String text, String taskType) {
                return Optional.of(new float[]{1.0f, 0.0f});
            }

            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public String model() {
                return TEST_MODEL;
            }
        };

        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM), new AtomicInteger()),
                repo, syncJob, embeddingClient);

        for (int i = 0; i < 205; i++) {
            service.recommend("Role " + i, "Middle", List.of("Java"), "Hanoi", "vi");
        }

        Outcome.Refused refused = new Outcome.Refused(CvCheckService.Refusal.BUSY);
        assertThat(refused.reason()).isEqualTo(CvCheckService.Refusal.BUSY);
    }

    /** An embedding client of {@link #TEST_MODEL} answering {@code vector} (empty when null) for every text. */
    private static LlmEmbeddingClient embedder(float[] vector) {
        return new LlmEmbeddingClient() {
            @Override
            public Optional<float[]> embed(String text, String taskType) {
                return Optional.ofNullable(vector);
            }

            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public String model() {
                return TEST_MODEL;
            }
        };
    }

    private static List<JobPosting> strongPool(float[] vector, String model) {
        List<JobPosting> pool = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            pool.add(new JobPosting("TopCV", "s-" + i, "Java Engineer " + i, "Co " + i, "HCMC", "", "",
                    List.of("Java"), "Spring", "https://ex/s" + i, SYNCED_AT, vector, model));
        }
        return pool;
    }

    @Test
    void postingsTaggedWithAnotherModelAreNotComparedAndTheRolePathServesInstead() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        float[] queryVec = new float[]{1.0f, 0.0f};
        when(repo.findAllFresh(any(), anyInt())).thenReturn(strongPool(queryVec, "gemini-embedding-001"));
        when(repo.lastSyncedAtAny()).thenReturn(Optional.of(SYNCED_AT));
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(VN_POSTINGS);
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.of(SYNCED_AT));

        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM), new AtomicInteger()),
                repo, syncJob, embedder(queryVec));

        JsonNode payload = ((Outcome.Found) service.recommend("Java Engineer", "Middle", List.of("Java"), "HCMC"))
                .payload();

        verify(repo).findFreshByRoleKey(any(), any(), anyInt());
        assertThat(payload.path("jobs")).hasSize(2);
        assertThat(payload.path("jobs").get(0).path("applyUrl").asString()).contains("vn-");
    }

    @Test
    void aConfiguredThresholdOfHalfServesAPoolScoringFiftyFiveWhileTheDefaultDoesNot() {
        float[] queryVec = new float[]{1.0f, 0.0f};
        float[] at055 = new float[]{0.55f, (float) Math.sqrt(1 - 0.55 * 0.55)};

        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(repo.findAllFresh(any(), anyInt())).thenReturn(strongPool(at055, TEST_MODEL));
        when(repo.lastSyncedAtAny()).thenReturn(Optional.of(SYNCED_AT));
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(VN_POSTINGS);
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.of(SYNCED_AT));

        CvJobRecommendationService configured = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM), new AtomicInteger()),
                repo, syncJob, embedder(queryVec), 0.5);
        configured.recommend("Java Engineer", "Middle", List.of("Java"), "HCMC");
        verify(repo, never()).findFreshByRoleKey(any(), any(), anyInt());

        CvJobRecommendationService byDefault = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM), new AtomicInteger()),
                repo, syncJob, embedder(queryVec));
        byDefault.recommend("Java Engineer", "Middle", List.of("Java"), "HCMC");
        verify(repo).findFreshByRoleKey(any(), any(), anyInt());
    }

    @Test
    void anEmbedFailureStillReturnsLexicalRecommendations() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(VN_POSTINGS);
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.of(SYNCED_AT));

        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM), new AtomicInteger()),
                repo, syncJob, embedder(null));

        JsonNode payload = ((Outcome.Found) service.recommend("Java Backend Developer", "Middle", List.of("Java"),
                "HCMC")).payload();

        verify(repo, never()).findAllFresh(any(), anyInt());
        assertThat(payload.path("jobs")).hasSize(2);
    }

    @Test
    void aCachedAllFreshPoolBuiltBeforeAReembedIsReloadedOnceTheEmbeddedCountChanges() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        float[] queryVec = new float[]{1.0f, 0.0f};
        when(repo.findAllFresh(any(), anyInt()))
                .thenReturn(strongPool(queryVec, "gemini-embedding-001"), strongPool(queryVec, TEST_MODEL));
        when(repo.lastSyncedAtAny()).thenReturn(Optional.of(SYNCED_AT));
        when(repo.countEmbedded(TEST_MODEL)).thenReturn(0L, 3L, 3L);
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(VN_POSTINGS);
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.of(SYNCED_AT));
        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM), new AtomicInteger()),
                repo, syncJob, embedder(queryVec));

        JsonNode before = ((Outcome.Found) service.recommend("Java Engineer", "Middle", List.of("Java"), "HCMC"))
                .payload();
        JsonNode after = ((Outcome.Found) service.recommend("Java Engineer", "Middle", List.of("Java"), "HCMC"))
                .payload();
        service.recommend("Java Engineer", "Middle", List.of("Java"), "HCMC");

        assertThat(before.path("jobs").get(0).path("applyUrl").asString()).contains("vn-");
        assertThat(after.path("jobs").get(0).path("applyUrl").asString()).contains("/s");
        verify(repo, times(2)).findAllFresh(any(), anyInt());
    }

    @Test
    void aCachedRolePoolIsReloadedWhenTheEmbeddedCountChangesAndKeptWhileItDoesNot() {
        CvJobPostingRepository repo = mock(CvJobPostingRepository.class);
        CvJobFeedSyncJob syncJob = mock(CvJobFeedSyncJob.class);
        when(syncJob.refreshWindow()).thenReturn(Duration.ofDays(7));
        when(repo.findAllFresh(any(), anyInt())).thenReturn(List.of());
        when(repo.countEmbedded(TEST_MODEL)).thenReturn(1L, 1L, 2L);
        when(repo.findFreshByRoleKey(any(), any(), anyInt())).thenReturn(VN_POSTINGS);
        when(repo.lastSyncedAtForRole(any())).thenReturn(Optional.of(SYNCED_AT));
        CvJobRecommendationService service = new CvJobRecommendationService(
                slots(new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM), new AtomicInteger()),
                repo, syncJob, embedder(new float[]{1.0f, 0.0f}));

        service.recommend("Java Engineer", "Middle", List.of("Java"), "HCMC");
        service.recommend("Java Engineer", "Middle", List.of("Java"), "HCMC");
        verify(repo, times(1)).findFreshByRoleKey(any(), any(), anyInt());

        service.recommend("Java Engineer", "Middle", List.of("Java"), "HCMC");
        verify(repo, times(2)).findFreshByRoleKey(any(), any(), anyInt());
        verify(repo, times(3)).countEmbedded(TEST_MODEL);
    }
}
