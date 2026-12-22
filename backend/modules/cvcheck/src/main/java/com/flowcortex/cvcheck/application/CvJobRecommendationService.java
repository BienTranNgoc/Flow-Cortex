package com.flowcortex.cvcheck.application;

import com.flowcortex.cvcheck.application.CvCheckService.Refusal;
import com.flowcortex.cvcheck.application.CvRagRetriever.ScoredJob;
import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository;
import com.flowcortex.cvcheck.infrastructure.JobPosting;
import com.flowcortex.llm.api.LlmEmbeddingClient;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlots;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
public class CvJobRecommendationService {

    static final String RANK_SLOT = "cv-rank";

    private static final int MAX_CACHE_ENTRIES = 200;
    private static final String ALL_FRESH_CACHE_KEY = "__all_fresh__";
    private static final int ROLE_POOL_LIMIT = 30;
    private static final int RAG_POOL_LIMIT = 500;
    private static final int CANDIDATE_POOL_SIZE = 15;
    private static final int TOP_RESULTS = 6;
    /** The embedded count of a request with no query vector, which reads no count. */
    private static final long NOT_COUNTED = -1;

    private static final LlmEmbeddingClient NOOP_EMBEDDING = new LlmEmbeddingClient() {
        @Override
        public Optional<float[]> embed(String text, String taskType) {
            return Optional.empty();
        }

        @Override
        public boolean configured() {
            return false;
        }

        @Override
        public String model() {
            return "";
        }
    };

    private static final String RANK_PROMPT = """
            You are a technical career advisor in Vietnam. Given a candidate profile and a numbered list of real open
            job postings in Vietnam, pick the 5 to 6 best-matching jobs (by index) and evaluate each one.
            Rules:
            - Only pick indices that exist in the CANDIDATE JOBS list; never invent jobs or indices.
            - Score matchScore (0-100) honestly based on role, seniority, and skill overlap.
            - matchedSkills: list 2-5 concrete skills from the candidate that match the job.
            - summary: write 1-2 concise sentences strictly in %s explaining why this job fits.

            CANDIDATE PROFILE:
            - Target Role: %s
            - Seniority: %s
            - Top Skills: %s
            - Location: %s

            CANDIDATE JOBS:
            %s
            """;

    private static final String RANK_SCHEMA = """
            {"type":"object","required":["picks"],"properties":{
            "picks":{"type":"array","items":{"type":"object",
            "required":["index","matchScore","matchedSkills","summary"],
            "properties":{
            "index":{"type":"integer"},
            "matchScore":{"type":"integer"},
            "matchedSkills":{"type":"array","items":{"type":"string"}},
            "summary":{"type":"string"}}}}}}
            """;

    private final LlmSlots llm;
    private final CvJobPostingRepository repository;
    private final CvJobFeedSyncJob syncJob;
    private final LlmEmbeddingClient embeddingClient;
    private final double semanticMatchThreshold;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, CachedPool> poolCache = new ConcurrentHashMap<>();

    CvJobRecommendationService(LlmSlots llm, CvJobPostingRepository repository, CvJobFeedSyncJob syncJob) {
        this(llm, repository, syncJob, NOOP_EMBEDDING);
    }

    CvJobRecommendationService(
            LlmSlots llm,
            CvJobPostingRepository repository,
            CvJobFeedSyncJob syncJob,
            LlmEmbeddingClient embeddingClient) {
        this(llm, repository, syncJob, embeddingClient, CvRagRetriever.SEMANTIC_MATCH_THRESHOLD);
    }

    /**
     * @param semanticMatchThreshold the semantic score a posting needs to count as a strong match; it depends on
     *                               the embedding model's score scale, so it is configured with the model
     */
    @Autowired
    CvJobRecommendationService(
            LlmSlots llm,
            CvJobPostingRepository repository,
            CvJobFeedSyncJob syncJob,
            LlmEmbeddingClient embeddingClient,
            @Value("${flowcortex.cvcheck.semantic-match-threshold:0.65}") double semanticMatchThreshold) {
        this.llm = llm;
        this.repository = repository;
        this.syncJob = syncJob;
        this.embeddingClient = embeddingClient;
        this.semanticMatchThreshold = semanticMatchThreshold;
    }

    public Outcome recommend(String primaryRole, String seniority, List<String> topSkills, String location) {
        return recommend(primaryRole, seniority, topSkills, location, "vi");
    }

    public Outcome recommend(String primaryRole, String seniority, List<String> topSkills, String location,
            String lang) {
        boolean en = CvDeterministicAuditor.isEnglish(lang);
        String role = primaryRole.strip();
        String level = (seniority == null || seniority.isBlank()) ? "Middle" : seniority.strip();
        String loc = (location == null || location.isBlank()) ? "Vietnam" : location.strip();
        List<String> skills = topSkills == null ? List.of() : topSkills.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::strip)
                .limit(6)
                .toList();

        String roleKey = normalizeRoleKey(role);
        Instant now = Instant.now();
        Instant cutoff = now.minus(syncJob.refreshWindow());

        float[] queryVector = embedCandidate(role, level, skills, loc);
        RetrievalResult retrieval = retrieveCandidates(roleKey, role, level, skills, loc, queryVector, now, cutoff);

        if (retrieval.candidates().isEmpty()) {
            return new Outcome.Found(
                    buildBasePayload(role, skills, loc, retrieval.syncedAt(), false, syncJob.providerConfigured()));
        }

        ObjectNode payload = rankWithLlm(retrieval.candidates(), role, level, skills, loc,
                retrieval.syncedAt(), retrieval.cached(), en)
                .orElseGet(() -> fallbackPayload(retrieval.candidates(), role, skills, loc,
                        retrieval.syncedAt(), retrieval.cached(), en));
        return new Outcome.Found(payload);
    }

    private float[] embedCandidate(String role, String level, List<String> skills, String location) {
        if (!embeddingClient.configured()) {
            return null;
        }
        List<String> maskedSkills = skills.stream().map(CvPiiMasker::mask).toList();
        String queryText = CvRagRetriever.candidateQueryText(
                CvPiiMasker.mask(role), CvPiiMasker.mask(level), maskedSkills, CvPiiMasker.mask(location));
        return embeddingClient.embed(queryText, CvRagRetriever.TASK_QUERY).orElse(null);
    }

    private RetrievalResult retrieveCandidates(
            String roleKey,
            String role,
            String level,
            List<String> skills,
            String loc,
            float[] queryVector,
            Instant now,
            Instant cutoff) {
        // A sync that embeds, re-embeds or prunes postings changes this count, and a cached pool read before it
        // would keep their old vectors; without a query vector the stored vectors are not used, so no count.
        long embedded = queryVector == null ? NOT_COUNTED : repository.countEmbedded(embeddingClient.model());
        if (queryVector != null) {
            CachedPool allFreshPool = poolCache.get(ALL_FRESH_CACHE_KEY);
            List<JobPosting> allFresh;
            Optional<Instant> allFreshSyncedAt;
            if (usable(allFreshPool, now, embedded)) {
                allFresh = allFreshPool.jobs();
                allFreshSyncedAt = allFreshPool.syncedAt();
            } else {
                allFresh = repository.findAllFresh(cutoff, RAG_POOL_LIMIT);
                allFreshSyncedAt = allFresh.isEmpty() ? Optional.empty() : repository.lastSyncedAtAny();
                if (!allFresh.isEmpty()) {
                    putPool(ALL_FRESH_CACHE_KEY,
                            new CachedPool(allFresh, allFreshSyncedAt,
                                    allFreshSyncedAt.orElse(now).plus(syncJob.refreshWindow()), embedded),
                            now);
                }
            }
            if (!allFresh.isEmpty()) {
                List<ScoredJob> ragRanked = CvRagRetriever.rank(
                        allFresh, queryVector, embeddingClient.model(), role, level, skills, loc, CANDIDATE_POOL_SIZE);
                if (CvRagRetriever.hasStrongSemanticMatches(ragRanked, semanticMatchThreshold)) {
                    return new RetrievalResult(ragRanked, allFreshSyncedAt, true);
                }
            }
        }

        boolean servedFromStore = true;
        List<JobPosting> roleJobs;
        Optional<Instant> syncedAt;
        CachedPool pool = poolCache.get(roleKey);
        if (usable(pool, now, embedded)) {
            roleJobs = pool.jobs();
            syncedAt = pool.syncedAt();
        } else {
            roleJobs = repository.findFreshByRoleKey(roleKey, cutoff, ROLE_POOL_LIMIT);
            syncedAt = repository.lastSyncedAtForRole(roleKey);
            if (roleJobs.isEmpty()) {
                servedFromStore = false;
                roleJobs = syncJob.fetchAndStoreForRole(roleKey, role, loc);
                syncedAt = roleJobs.isEmpty() ? Optional.empty() : Optional.of(now);
                if (!roleJobs.isEmpty()) {
                    poolCache.remove(ALL_FRESH_CACHE_KEY);
                }
            }
            if (!roleJobs.isEmpty()) {
                putPool(roleKey, new CachedPool(roleJobs, syncedAt, syncedAt.orElse(now).plus(syncJob.refreshWindow()),
                        embedded), now);
            }
        }

        if (roleJobs.isEmpty()) {
            return new RetrievalResult(List.of(), syncedAt, false);
        }
        List<ScoredJob> candidates = CvRagRetriever.rank(
                roleJobs, queryVector, embeddingClient.model(), role, level, skills, loc, CANDIDATE_POOL_SIZE);
        return new RetrievalResult(candidates, syncedAt, servedFromStore);
    }

    private Optional<ObjectNode> rankWithLlm(
            List<ScoredJob> candidates,
            String role,
            String level,
            List<String> skills,
            String location,
            Optional<Instant> syncedAt,
            boolean cached,
            boolean en) {
        StringBuilder jobList = new StringBuilder();
        for (int i = 0; i < candidates.size(); i++) {
            JobPosting job = candidates.get(i).job();
            jobList.append('[').append(i).append("] ")
                    .append(job.title()).append(" @ ").append(job.company())
                    .append(" | ").append(job.location());
            if (!job.workMode().isBlank()) {
                jobList.append(" | ").append(job.workMode());
            }
            if (!job.salary().isBlank()) {
                jobList.append(" | ").append(job.salary());
            }
            if (!job.description().isBlank()) {
                String snippet = job.description().length() > 220
                        ? job.description().substring(0, 220) + "..."
                        : job.description();
                jobList.append(" | ").append(snippet);
            }
            jobList.append('\n');
        }

        String skillsText = skills.isEmpty() ? role : String.join(", ", skills);
        String prompt = RANK_PROMPT.formatted(en ? "English" : "Vietnamese", CvPiiMasker.mask(role),
                CvPiiMasker.mask(level), CvPiiMasker.mask(skillsText), CvPiiMasker.mask(location), jobList);
        LlmJsonResult result = llm.generateJson(RANK_SLOT, prompt, RANK_SCHEMA);
        if (!(result instanceof LlmJsonResult.Answered answered)) {
            return Optional.empty();
        }

        try {
            JsonNode root = json.readTree(answered.json());
            JsonNode picks = root.path("picks");
            if (!picks.isArray() || picks.isEmpty()) {
                return Optional.empty();
            }

            ObjectNode payload = buildBasePayload(role, skills, location, syncedAt, cached, syncJob.providerConfigured());
            ArrayNode jobs = (ArrayNode) payload.get("jobs");
            Set<Integer> seen = new LinkedHashSet<>();

            for (JsonNode pick : picks) {
                int idx = pick.path("index").asInt(-1);
                if (idx < 0 || idx >= candidates.size() || !seen.add(idx)) {
                    continue;
                }
                JobPosting posting = candidates.get(idx).job();
                int score = Math.max(0, Math.min(100, pick.path("matchScore").asInt(75)));
                List<String> matched = new ArrayList<>();
                for (JsonNode sk : pick.path("matchedSkills")) {
                    if (sk.isString() && !sk.asString().isBlank()) {
                        matched.add(sk.asString().strip());
                    }
                }
                String summary = pick.path("summary").asString("").strip();
                appendJobNode(jobs, posting, score, matched, summary);
                if (jobs.size() >= TOP_RESULTS) {
                    break;
                }
            }
            return jobs.isEmpty() ? Optional.empty() : Optional.of(payload);
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    private ObjectNode fallbackPayload(
            List<ScoredJob> candidates,
            String role,
            List<String> skills,
            String location,
            Optional<Instant> syncedAt,
            boolean cached,
            boolean en) {
        ObjectNode payload = buildBasePayload(role, skills, location, syncedAt, cached, syncJob.providerConfigured());
        ArrayNode jobs = (ArrayNode) payload.get("jobs");
        for (int i = 0; i < Math.min(TOP_RESULTS, candidates.size()); i++) {
            ScoredJob scored = candidates.get(i);
            JobPosting posting = scored.job();
            int pct = scored.semanticScore() > 0
                    ? Math.min(96, Math.max(55, (int) Math.round(scored.hybridScore() * 100)))
                    : Math.min(92, Math.max(60, 60 + scored.lexicalScore() * 4));
            String defaultSummary = en
                    ? posting.title() + " at " + posting.company() + " (" + posting.location() + ")."
                    : "Vị trí " + posting.title() + " tại " + posting.company() + " (" + posting.location() + ").";
            String summary = fallbackSummary(posting.description(), defaultSummary);
            appendJobNode(jobs, posting, pct, scored.matchedSkills(), summary);
        }
        return payload;
    }

    private static String fallbackSummary(String description, String defaultSummary) {
        if (description.isBlank()) {
            return defaultSummary;
        }
        return description.length() > 160 ? description.substring(0, 160) + "..." : description;
    }

    private void appendJobNode(ArrayNode jobs, JobPosting posting, int matchScore, List<String> matchedSkills,
            String summary) {
        ObjectNode node = jobs.addObject();
        node.put("title", posting.title());
        node.put("company", posting.company());
        node.put("location", posting.location());
        node.put("salary", posting.salary());
        node.put("workMode", posting.workMode());
        node.put("matchScore", matchScore);
        ArrayNode skNode = node.putArray("matchedSkills");
        for (String sk : matchedSkills) {
            skNode.add(sk);
        }
        node.put("summary", summary);
        node.put("source", posting.source());
        node.put("applyUrl", posting.applyUrl());
    }

    static String normalizeRoleKey(String role) {
        return role.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9+#.\\s]+", " ")
                .replaceAll("\\s+", " ").strip();
    }

    private ObjectNode buildBasePayload(String role, List<String> skills, String location,
            Optional<Instant> syncedAt, boolean cached, boolean configured) {
        ObjectNode payload = json.createObjectNode();
        payload.putArray("jobs");
        payload.set("searchLinks", buildSearchLinks(role, skills, location));
        if (syncedAt.isPresent()) {
            payload.put("lastSyncedAt", syncedAt.get().toString());
        } else {
            payload.putNull("lastSyncedAt");
        }
        payload.put("cached", cached);
        payload.put("configured", configured);
        return payload;
    }

    private ArrayNode buildSearchLinks(String role, List<String> skills, String location) {
        String query = skills.isEmpty() ? role : role + " " + skills.getFirst();
        String encodedQuery = encode(query);
        String encodedRole = encode(role);
        String encodedLocation = encode(location);
        String slug = role.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");

        ArrayNode links = json.createArrayNode();
        addLink(links, "ITviec", "https://itviec.com/it-jobs/" + (slug.isBlank() ? encodedRole : slug));
        addLink(links, "TopCV", "https://www.topcv.vn/tim-viec-lam-" + (slug.isBlank() ? encodedRole : slug));
        addLink(links, "LinkedIn",
                "https://www.linkedin.com/jobs/search/?keywords=" + encodedQuery + "&location=" + encodedLocation);
        addLink(links, "TopDev", "https://topdev.vn/jobs/search?keyword=" + encodedRole);
        return links;
    }

    private static void addLink(ArrayNode links, String label, String url) {
        ObjectNode node = links.addObject();
        node.put("label", label);
        node.put("url", url);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private void putPool(String roleKey, CachedPool pool, Instant now) {
        if (poolCache.size() >= MAX_CACHE_ENTRIES) {
            poolCache.entrySet().removeIf(e -> !e.getValue().expiresAt().isAfter(now));
            if (poolCache.size() >= MAX_CACHE_ENTRIES) {
                poolCache.clear();
            }
        }
        poolCache.put(roleKey, pool);
    }

    private record RetrievalResult(List<ScoredJob> candidates, Optional<Instant> syncedAt, boolean cached) {
    }

    /**
     * A cached pool serves while it has not expired and, when {@code embedded} was counted, while the number of
     * stored vectors of the configured model still equals the one it was read with.
     */
    private static boolean usable(CachedPool pool, Instant now, long embedded) {
        return pool != null && pool.expiresAt().isAfter(now)
                && (embedded == NOT_COUNTED || pool.embedded() == embedded);
    }

    /**
     * The postings of one role, shared by every member; nothing derived from a member's profile is kept here.
     * {@code embedded} is the count of stored vectors of the configured model when it was read.
     */
    private record CachedPool(List<JobPosting> jobs, Optional<Instant> syncedAt, Instant expiresAt, long embedded) {
    }

    public sealed interface Outcome permits Outcome.Found, Outcome.Refused {

        record Found(JsonNode payload) implements Outcome {
        }

        record Refused(Refusal reason) implements Outcome {
        }
    }
}
