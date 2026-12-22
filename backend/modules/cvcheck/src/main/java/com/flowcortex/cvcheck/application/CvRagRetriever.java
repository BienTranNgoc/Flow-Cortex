package com.flowcortex.cvcheck.application;

import com.flowcortex.cvcheck.infrastructure.JobPosting;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class CvRagRetriever {

    static final String TASK_DOCUMENT = "RETRIEVAL_DOCUMENT";
    static final String TASK_QUERY = "RETRIEVAL_QUERY";
    /** The default strong-match threshold, tuned for Gemini; {@code flowcortex.cvcheck.semantic-match-threshold}. */
    static final double SEMANTIC_MATCH_THRESHOLD = 0.65;
    static final int MIN_SEMANTIC_MATCHES = 3;

    private static final double WEIGHT_SEMANTIC = 0.70;
    private static final double WEIGHT_LOCATION = 0.20;
    private static final double WEIGHT_KEYWORD = 0.10;

    private CvRagRetriever() {
    }

    record ScoredJob(JobPosting job, double hybridScore, double semanticScore, int lexicalScore,
            List<String> matchedSkills) {
    }

    static double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            double va = a[i];
            double vb = b[i];
            dot += va * vb;
            normA += va * va;
            normB += vb * vb;
        }
        if (normA == 0.0 || normB == 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    static String jobDocumentText(JobPosting job) {
        StringBuilder sb = new StringBuilder();
        sb.append(job.title());
        if (!job.company().isBlank()) {
            sb.append(" at ").append(job.company());
        }
        if (!job.location().isBlank()) {
            sb.append(" | Location: ").append(job.location());
        }
        if (!job.workMode().isBlank()) {
            sb.append(" | Mode: ").append(job.workMode());
        }
        if (!job.tags().isEmpty()) {
            sb.append(" | Skills: ").append(String.join(", ", job.tags()));
        }
        if (!job.description().isBlank()) {
            String desc = job.description().length() > 1500
                    ? job.description().substring(0, 1500)
                    : job.description();
            sb.append(" | Description: ").append(desc);
        }
        return sb.toString();
    }

    static String candidateQueryText(String role, String level, List<String> skills, String location) {
        StringBuilder sb = new StringBuilder();
        sb.append("Role: ").append(role);
        if (level != null && !level.isBlank()) {
            sb.append(" | Seniority: ").append(level);
        }
        if (skills != null && !skills.isEmpty()) {
            sb.append(" | Skills: ").append(String.join(", ", skills));
        }
        if (location != null && !location.isBlank()) {
            sb.append(" | Location: ").append(location);
        }
        return sb.toString();
    }

    static List<ScoredJob> rank(
            List<JobPosting> postings,
            float[] queryEmbedding,
            String embeddingModel,
            String role,
            String level,
            List<String> skills,
            String location,
            int limit) {
        List<String> roleTokens = tokenize(role);
        String levelLower = level == null ? "" : level.toLowerCase(Locale.ROOT);
        List<String> lowerSkills = skills.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
        List<String> locationTokens = tokenize(location);

        Map<String, JobPosting> unique = new LinkedHashMap<>();
        for (JobPosting job : postings) {
            String key = job.source() + "::" + job.externalId();
            JobPosting prev = unique.get(key);
            if (prev == null
                    || (usableVector(prev, embeddingModel) == null && usableVector(job, embeddingModel) != null)) {
                unique.put(key, job);
            }
        }

        boolean hasQueryVector = queryEmbedding != null && queryEmbedding.length > 0;
        return unique.values().stream()
                .map(job -> scoreOne(job, usableVector(job, embeddingModel), queryEmbedding, hasQueryVector,
                        roleTokens, levelLower, skills, lowerSkills, locationTokens))
                .sorted(Comparator.comparingDouble(ScoredJob::hybridScore)
                        .thenComparingInt(ScoredJob::lexicalScore)
                        .reversed())
                .limit(limit)
                .toList();
    }

    static boolean hasStrongSemanticMatches(List<ScoredJob> ranked, double threshold) {
        long strongCount = ranked.stream()
                .filter(s -> s.semanticScore() >= threshold)
                .count();
        return strongCount >= MIN_SEMANTIC_MATCHES;
    }

    /**
     * The posting's vector when the configured model made it, else null: a vector of another model, or one with
     * no model, lives in another space and is never compared with the query vector.
     */
    private static float[] usableVector(JobPosting job, String embeddingModel) {
        return embeddingModel != null && embeddingModel.equals(job.embeddingModel()) ? job.embedding() : null;
    }

    private static ScoredJob scoreOne(
            JobPosting job,
            float[] jobEmbedding,
            float[] queryEmbedding,
            boolean hasQueryVector,
            List<String> roleTokens,
            String levelLower,
            List<String> skills,
            List<String> lowerSkills,
            List<String> locationTokens) {
        String haystack = (job.title() + " " + String.join(" ", job.tags()) + " " + job.description())
                .toLowerCase(Locale.ROOT);
        String titleLower = job.title().toLowerCase(Locale.ROOT);
        String jobLocLower = job.location().toLowerCase(Locale.ROOT);

        int lexical = 0;
        int roleHits = 0;
        for (String token : roleTokens) {
            if (titleLower.contains(token)) {
                lexical += 4;
                roleHits++;
            } else if (haystack.contains(token)) {
                lexical += 1;
                roleHits++;
            }
        }
        if (!levelLower.isBlank() && titleLower.contains(levelLower)) {
            lexical += 3;
        }
        int locHits = 0;
        for (String locTok : locationTokens) {
            if (jobLocLower.contains(locTok)) {
                lexical += 2;
                locHits++;
            }
        }
        List<String> matched = new ArrayList<>();
        for (int i = 0; i < lowerSkills.size(); i++) {
            if (haystack.contains(lowerSkills.get(i))) {
                lexical += 3;
                matched.add(skills.get(i));
            }
        }

        double locScore = locationTokens.isEmpty() ? 0.5 : Math.min(1.0, (double) locHits / locationTokens.size());
        int denom = Math.max(1, roleTokens.size() + lowerSkills.size());
        double kwScore = Math.min(1.0, (double) (roleHits + matched.size()) / denom);

        double semantic = 0.0;
        double hybrid;
        if (hasQueryVector && jobEmbedding != null) {
            semantic = Math.max(0.0, cosineSimilarity(queryEmbedding, jobEmbedding));
            hybrid = WEIGHT_SEMANTIC * semantic + WEIGHT_LOCATION * locScore + WEIGHT_KEYWORD * kwScore;
        } else {
            hybrid = 0.30 * locScore + 0.70 * kwScore;
        }
        return new ScoredJob(job, hybrid, semantic, lexical, matched);
    }

    private static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return List.of(text.toLowerCase(Locale.ROOT).split("[^a-z0-9+#.]+")).stream()
                .filter(t -> t.length() >= 2)
                .toList();
    }
}
