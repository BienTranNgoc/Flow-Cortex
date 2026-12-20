package com.flowcortex.cvcheck.application;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlots;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class CvCheckService {

    public static final String SLOT = "cv-check";
    public static final int MAX_CV_CHARS = 20_000;
    public static final int MAX_JD_CHARS = 10_000;

    private static final String STANDALONE_PROMPT = """
            You are a senior technical recruiter and executive resume reviewer applying the international
            Google XYZ · Harvard OCS · SHRM ATS evaluation standard (G-Eval anchored rubric).
            FIRST, determine whether the uploaded document is actually a candidate's CV / Resume.
            If it is NOT a CV/Resume (e.g. a job description/JD, invoice, receipt, textbook/lecture notes,
            research paper, contract, slide deck, or unrelated article), set isCv=false, explain briefly in
            notCvReason (1 concise sentence strictly in %s), and set all numeric scores to 0.
            Otherwise set isCv=true, notCvReason="", and evaluate this candidate's CV strictly using only
            evidence present in the CV; never invent facts or metrics.

            Score each dimension 0-100 using these anchored bands:
            - 90-100 (Exemplary / Tier 1): Concrete evidence exceeds top-tier benchmarks; strong metrics, zero fluff.
            - 75-89 (Proficient / Tier 2 - SHRM 75+ Benchmark): Solid, recruiter-ready, minor areas to sharpen.
            - 60-74 (Conditional / Tier 3): Acceptable baseline but lacks quantification, depth, or ATS polish.
            - 0-59 (Substandard / Tier 4): Passive task lists, missing critical structure, or major gaps.

            Dimensions & Standards:
            - experienceImpact (Weight 30%% — Google XYZ / STAR): Measurable outcomes
              ("Accomplished X as measured by Y, by doing Z"), scale, and strong action verbs.
              Penalize passive responsibility lists.
            - hardSkills (Weight 25%% — ESCO / O*NET): Technical depth, modern stack proficiency,
              and concrete proof of skills applied in projects/roles.
            - atsCompliance (Weight 20%% — SHRM / Enterprise ATS): Clean sectioning, parseable structure,
              contact completeness, and industry keyword density.
            - domainRelevance (Weight 15%% — Harvard OCS): Reverse-chronological clarity, consistent
              career progression, and credible professional positioning.
            - softSkills (Weight 10%% — SHRM / Harvard Tone): Ownership, collaboration, leadership signals,
              concise active-voice writing.

            overallScore: Weighted score (0-100) using
              0.30*experienceImpact + 0.25*hardSkills + 0.20*atsCompliance
              + 0.15*domainRelevance + 0.10*softSkills.
            OUTPUT LANGUAGE REQUIREMENT: Write ALL text fields (strengths, weaknesses,
              rewrittenBullets[].section, rewrittenBullets[].improved, rewrittenBullets[].reason,
              interviewQuestions[].question, interviewQuestions[].suggestedAnswer) strictly in %s.
            strengths: 3-5 concrete strong points backed by evidence in the CV.
            weaknesses: 3-5 specific weaknesses or gaps referencing the international standards above.
            missingKeywords: 4-8 important industry keywords or certifications that would elevate this CV.
            rewrittenBullets: Select up to 5 weak, passive, or vague bullets in the CV and propose
              actionable CV revisions. Each item must have:
              - section: The CV section where this bullet belongs (e.g. "Kinh nghiệm làm việc",
                "Dự án", "Tóm tắt năng lực" or English equivalent).
              - original: The original bullet or sentence from the CV.
              - improved: Rewritten in Google XYZ / STAR style with strong action verbs (never
                fabricate fake numbers; use placeholders like [X%%] if a metric is missing).
              - reason: 1 concise sentence explaining what was weak and how this revision helps.
            interviewQuestions: 5-8 insightful technical and behavioral interview questions hiring
              managers will likely ask based on this CV. Each item must have:
              - question: The interview question.
              - suggestedAnswer: Concise, practical answer guidance (2-4 sentences or STAR talking points)
                grounded strictly in the candidate's actual CV experience (never fabricate fake metrics).
            jobProfile: Extract the candidate's target job search profile from the CV:
            - primaryRole: Concise standard job title (e.g. "Java Backend Developer", "Frontend React Engineer").
            - seniority: Estimated level ("Intern", "Fresher", "Junior", "Middle", "Senior", or "Lead").
            - topSkills: 4-6 strongest concrete technical or domain skills from the CV.
            - location: City or country inferred from the CV (default to "Vietnam" if unspecified).

            CANDIDATE CV:
            %s

            FINAL REMINDER — OUTPUT LANGUAGE: Every single prose item in strengths, weaknesses,
            rewrittenBullets[].section, rewrittenBullets[].improved, rewrittenBullets[].reason,
            interviewQuestions[].question, and interviewQuestions[].suggestedAnswer MUST be written
            strictly in %s.
            Do NOT reply in English if %s is Vietnamese.
            """;

    private static final String JD_PROMPT = """
            You are a senior technical recruiter and executive resume reviewer applying the international
            Google XYZ · Harvard OCS · SHRM ATS evaluation standard to evaluate how well this candidate's
            CV fits the target Job Description (JD).
            Two separate inputs are provided below inside <<<CANDIDATE_CV>>> and <<<JOB_DESCRIPTION>>>.
            STEP 1 — Validate <<<CANDIDATE_CV>>> ONLY: Determine whether <<<CANDIDATE_CV>>> is actually a
            candidate's CV / Resume. NEVER set isCv=false because of the Job Description.
            If <<<CANDIDATE_CV>>> is NOT a CV/Resume (e.g. an invoice, receipt, textbook, contract, or
            unrelated file), set isCv=false, explain briefly in notCvReason (1 concise sentence strictly
            in %s), set isValidJd=true, notJdReason="", set all numeric scores to 0, and leave jdFit empty
            with level="WEAK_FIT".
            STEP 2 — Validate <<<JOB_DESCRIPTION>>> ONLY: If <<<CANDIDATE_CV>>> IS a valid CV (isCv=true),
            determine whether <<<JOB_DESCRIPTION>>> is a real, meaningful job description or hiring
            requirement (role, responsibilities, or required skills). If it is NOT a real JD (e.g. a joke,
            random chatter, nonsense, unrelated essay, or too vague to evaluate a candidate against), set
            isCv=true, notCvReason="", isValidJd=false, explain briefly in notJdReason (1 concise sentence
            strictly in %s), set all numeric scores to 0, and leave jdFit empty with level="WEAK_FIT".
            STEP 3 — If BOTH are valid, set isCv=true, notCvReason="", isValidJd=true, notJdReason="", and
            evaluate <<<CANDIDATE_CV>>> strictly against <<<JOB_DESCRIPTION>>> using only evidence present
            in the CV; never invent experience or metrics.

            Score each dimension 0-100 against the JD using these anchored bands:
            - 90-100 (Exemplary / Tier 1): Exceeds JD requirements with strong quantified evidence.
            - 75-89 (Proficient / Tier 2 - SHRM 75+ Benchmark): Meets core JD requirements, interview-ready.
            - 60-74 (Conditional / Tier 3): Partial JD match; missing several key skills or depth.
            - 0-59 (Substandard / Tier 4): Poor fit for this JD or missing critical must-have requirements.

            Dimensions & Standards (evaluated relative to the JD):
            - experienceImpact (Weight 30%% — Google XYZ / STAR): Measurable outcomes relevant to the JD.
            - hardSkills (Weight 25%% — ESCO / O*NET): Match against the JD's required tech stack and tools.
            - atsCompliance (Weight 20%% — SHRM / Enterprise ATS): Structure and JD keyword alignment.
            - domainRelevance (Weight 15%% — Harvard OCS): Role level, seniority, and domain fit with the JD.
            - softSkills (Weight 10%% — SHRM / Harvard Tone): Ownership, collaboration, communication signals.

            overallScore: Weighted JD-fit score (0-100) using
              0.30*experienceImpact + 0.25*hardSkills + 0.20*atsCompliance
              + 0.15*domainRelevance + 0.10*softSkills.
            OUTPUT LANGUAGE REQUIREMENT: Write ALL text fields (strengths, weaknesses,
              rewrittenBullets[].section, rewrittenBullets[].improved, rewrittenBullets[].reason,
              interviewQuestions[].question, interviewQuestions[].suggestedAnswer, jdFit.summary,
              jdFit.matchedRequirements, jdFit.missingRequirements) strictly in %s.
            jdFit: Direct hiring verdict for this CV against the JD:
            - level: "STRONG_FIT" (overallScore >= 75 and meets must-haves), "MODERATE_FIT" (60-74 or minor
              gaps), or "WEAK_FIT" (< 60 or missing core must-have requirements).
            - summary: 1-2 concise sentences explaining clearly whether this CV fits the JD and why.
            - matchedRequirements: 3-5 concrete JD requirements the candidate clearly satisfies.
            - missingRequirements: 2-5 concrete JD requirements missing or weak in the CV.
            strengths: 3-5 strong points from the CV that support applying to this JD.
            weaknesses: 3-5 specific gaps compared to the JD and international standards.
            missingKeywords: 4-8 important keywords from the JD missing in the CV.
            rewrittenBullets: Select up to 5 CV bullets and propose revisions tailored to this JD.
              Each item must have:
              - section: The CV section where this bullet belongs.
              - original: The original bullet or sentence from the CV.
              - improved: Rewritten in Google XYZ / STAR style tailored to this JD (never fabricate
                fake numbers; use placeholders like [X%%] if a metric is missing).
              - reason: 1 concise sentence explaining how this revision closes a JD gap or improves impact.
            interviewQuestions: 5-8 targeted technical and behavioral questions probing JD fit and gaps.
              Each item must have:
              - question: The interview question.
              - suggestedAnswer: Concise, practical answer guidance (2-4 sentences or STAR talking points)
                grounded in the candidate's actual CV experience and addressing any JD gap constructively
                (never fabricate fake experience or metrics).
            jobProfile: Extract primaryRole, seniority, topSkills (4-6 skills), and location from the CV.

            <<<CANDIDATE_CV>>>
            %s
            <<<END_CANDIDATE_CV>>>

            <<<JOB_DESCRIPTION>>>
            %s
            <<<END_JOB_DESCRIPTION>>>

            FINAL REMINDER — OUTPUT LANGUAGE: Every single prose item in notCvReason, notJdReason,
            jdFit.summary, jdFit.matchedRequirements, jdFit.missingRequirements, strengths, weaknesses,
            rewrittenBullets[].section, rewrittenBullets[].improved, rewrittenBullets[].reason,
            interviewQuestions[].question, and interviewQuestions[].suggestedAnswer MUST be written
            strictly in %s.
            Do NOT reply in English if %s is Vietnamese.
            """;

    private static final String SCHEMA = """
            {"type":"object","required":["isCv","notCvReason","overallScore","dimensions","strengths","weaknesses",
            "missingKeywords","rewrittenBullets","interviewQuestions","jobProfile"],"properties":{
            "isCv":{"type":"boolean"},
            "notCvReason":{"type":"string"},
            "overallScore":{"type":"integer"},
            "dimensions":{"type":"object","required":["hardSkills","experienceImpact","softSkills","atsCompliance",
            "domainRelevance"],"properties":{"hardSkills":{"type":"integer"},"experienceImpact":{"type":"integer"},
            "softSkills":{"type":"integer"},"atsCompliance":{"type":"integer"},"domainRelevance":{"type":"integer"}}},
            "strengths":{"type":"array","items":{"type":"string"}},
            "weaknesses":{"type":"array","items":{"type":"string"}},
            "missingKeywords":{"type":"array","items":{"type":"string"}},
            "rewrittenBullets":{"type":"array","items":{"type":"object",
            "required":["section","original","improved","reason"],
            "properties":{"section":{"type":"string"},"original":{"type":"string"},
            "improved":{"type":"string"},"reason":{"type":"string"}}}},
            "interviewQuestions":{"type":"array","items":{"type":"object","required":["question","suggestedAnswer"],
            "properties":{"question":{"type":"string"},"suggestedAnswer":{"type":"string"}}}},
            "jobProfile":{"type":"object","required":["primaryRole","seniority","topSkills","location"],
            "properties":{"primaryRole":{"type":"string"},"seniority":{"type":"string"},
            "topSkills":{"type":"array","items":{"type":"string"}},"location":{"type":"string"}}}}}
            """;

    private static final String JD_SCHEMA = """
            {"type":"object","required":["isCv","notCvReason","isValidJd","notJdReason","overallScore","dimensions",
            "jdFit","strengths","weaknesses","missingKeywords","rewrittenBullets","interviewQuestions","jobProfile"],
            "properties":{
            "isCv":{"type":"boolean"},
            "notCvReason":{"type":"string"},
            "isValidJd":{"type":"boolean"},
            "notJdReason":{"type":"string"},
            "overallScore":{"type":"integer"},
            "dimensions":{"type":"object","required":["hardSkills","experienceImpact","softSkills","atsCompliance",
            "domainRelevance"],"properties":{"hardSkills":{"type":"integer"},"experienceImpact":{"type":"integer"},
            "softSkills":{"type":"integer"},"atsCompliance":{"type":"integer"},"domainRelevance":{"type":"integer"}}},
            "jdFit":{"type":"object","required":["level","summary","matchedRequirements","missingRequirements"],
            "properties":{"level":{"type":"string","enum":["STRONG_FIT","MODERATE_FIT","WEAK_FIT"]},
            "summary":{"type":"string"},
            "matchedRequirements":{"type":"array","items":{"type":"string"}},
            "missingRequirements":{"type":"array","items":{"type":"string"}}}},
            "strengths":{"type":"array","items":{"type":"string"}},
            "weaknesses":{"type":"array","items":{"type":"string"}},
            "missingKeywords":{"type":"array","items":{"type":"string"}},
            "rewrittenBullets":{"type":"array","items":{"type":"object",
            "required":["section","original","improved","reason"],
            "properties":{"section":{"type":"string"},"original":{"type":"string"},
            "improved":{"type":"string"},"reason":{"type":"string"}}}},
            "interviewQuestions":{"type":"array","items":{"type":"object","required":["question","suggestedAnswer"],
            "properties":{"question":{"type":"string"},"suggestedAnswer":{"type":"string"}}}},
            "jobProfile":{"type":"object","required":["primaryRole","seniority","topSkills","location"],
            "properties":{"primaryRole":{"type":"string"},"seniority":{"type":"string"},
            "topSkills":{"type":"array","items":{"type":"string"}},"location":{"type":"string"}}}}}
            """;

    private final LlmSlots llm;
    private final ObjectMapper json = new ObjectMapper();

    CvCheckService(LlmSlots llm) {
        this.llm = llm;
    }

    public Outcome check(String cvText) {
        return check(cvText, null, 0, "vi");
    }

    public Outcome check(String cvText, String jobDescription) {
        return check(cvText, jobDescription, 0, "vi");
    }

    public Outcome check(String cvText, String jobDescription, int pageCount) {
        return check(cvText, jobDescription, pageCount, "vi");
    }

    public Outcome check(String cvText, String jobDescription, int pageCount, String lang) {
        if (cvText != null && cvText.length() > MAX_CV_CHARS) {
            return new Outcome.Refused(Refusal.NOT_A_CV, tooLong("cv-too-long", "cvText", MAX_CV_CHARS));
        }
        if (jobDescription != null && jobDescription.length() > MAX_JD_CHARS) {
            return new Outcome.Refused(Refusal.INVALID_JD, tooLong("jd-too-long", "jobDescription", MAX_JD_CHARS));
        }
        if (!CvValidityGate.looksLikeCv(cvText, pageCount)) {
            return new Outcome.Refused(Refusal.NOT_A_CV);
        }
        boolean hasJd = jobDescription != null && !jobDescription.isBlank();
        if (hasJd && !CvValidityGate.looksLikeJd(jobDescription)) {
            return new Outcome.Refused(Refusal.INVALID_JD);
        }
        String shortLang = CvDeterministicAuditor.isEnglish(lang) ? "English" : "Vietnamese";
        String outputLang = CvDeterministicAuditor.isEnglish(lang)
                ? "English"
                : "Vietnamese (Tiếng Việt — even if the CV and JD are written in English, every summary, "
                        + "matched/missing requirement, strength, weakness, rewritten bullet, interview question, "
                        + "and suggested answer MUST be in natural Vietnamese)";
        String promptCv = neutraliseMarkers(CvPiiMasker.mask(cvText));
        String prompt = hasJd
                ? JD_PROMPT.formatted(outputLang, outputLang, outputLang, promptCv,
                        neutraliseMarkers(CvPiiMasker.mask(jobDescription)), shortLang, shortLang)
                : STANDALONE_PROMPT.formatted(outputLang, outputLang, promptCv, shortLang, shortLang);
        String schema = hasJd ? JD_SCHEMA : SCHEMA;
        LlmJsonResult result = llm.generateJson(SLOT, prompt, schema);
        return switch (result) {
            case LlmJsonResult.Answered answered -> parse(answered.json(), cvText, pageCount, lang, hasJd);
            case LlmJsonResult.Blocked blocked -> new Outcome.Refused(Refusal.BLOCKED);
            case LlmJsonResult.Failed failed -> new Outcome.Refused(failed.kind() == LlmJsonResult.Kind.QUOTA_EXCEEDED
                    ? Refusal.BUSY : Refusal.UNAVAILABLE);
        };
    }

    private static String tooLong(String reason, String field, int max) {
        return reason + ": " + field + " must be at most " + max + " characters";
    }

    /** Runs of three or more angle brackets are cut to two, so an input cannot write a prompt block marker. */
    private static String neutraliseMarkers(String text) {
        return text.replaceAll("<{3,}", "<<").replaceAll(">{3,}", ">>");
    }

    private Outcome parse(String answer, String cvText, int pageCount, String lang, boolean hasJd) {
        try {
            JsonNode report = json.readTree(answer);
            if (report.has("isCv") && !report.path("isCv").asBoolean(true)) {
                String reason = report.path("notCvReason").asString("").strip();
                return new Outcome.Refused(Refusal.NOT_A_CV, reason.isEmpty() ? null : reason);
            }
            if (hasJd && report.has("isValidJd") && !report.path("isValidJd").asBoolean(true)) {
                String reason = report.path("notJdReason").asString("").strip();
                return new Outcome.Refused(Refusal.INVALID_JD, reason.isEmpty() ? null : reason);
            }
            if (!report.hasNonNull("overallScore")) {
                return new Outcome.Refused(Refusal.UNAVAILABLE);
            }
            if (report instanceof ObjectNode obj) {
                if (obj.path("dimensions").isObject()) {
                    obj.put("mode", hasJd ? "jd" : "standalone");
                }
                CvDeterministicAuditor.AuditResult audit = CvDeterministicAuditor.audit(cvText, pageCount, lang);
                CvScoringArbiter.arbitrate(obj, audit);
            }
            return new Outcome.Report(report);
        } catch (RuntimeException e) {
            return new Outcome.Refused(Refusal.UNAVAILABLE);
        }
    }

    public sealed interface Outcome permits Outcome.Report, Outcome.Refused {

        record Report(JsonNode report) implements Outcome {
        }

        record Refused(Refusal reason, String detail) implements Outcome {
            public Refused(Refusal reason) {
                this(reason, null);
            }
        }
    }

    public enum Refusal {
        NOT_A_CV, INVALID_JD, BLOCKED, BUSY, UNAVAILABLE
    }
}
