package com.flowcortex.cvcheck.api;

import java.util.List;

/**
 * Public port exposing CV evaluation and job recommendation capabilities to the workflow engine.
 * Neither operation charges credits; callers in the workflow engine handle step billing.
 */
public interface CvCheckCapabilities {

    /** Whether the CV check module is enabled by configuration. */
    boolean enabled();

    /**
     * Evaluates a candidate's CV text, optionally against a target Job Description.
     *
     * @param cvText         extracted resume text (non-blank)
     * @param jobDescription optional target JD; null or blank runs standalone evaluation
     * @param pageCount      PDF page count, or 0 for plain text input
     * @param lang           output language code ("vi" or "en"); defaults to "vi"
     * @return {@link EvalOutcome.Report} containing the JSON report, or {@link EvalOutcome.Refused}
     */
    EvalOutcome evaluate(String cvText, String jobDescription, int pageCount, String lang);

    /**
     * Recommends Vietnam job postings matching a candidate's job profile.
     *
     * @param primaryRole target job title (non-blank)
     * @param seniority   optional seniority level (defaults to "Middle")
     * @param topSkills   optional list of candidate skills
     * @param location    optional location (defaults to "Vietnam")
     * @param lang        output language code ("vi" or "en"); defaults to "vi"
     * @return {@link JobsOutcome.Found} containing the JSON payload, or {@link JobsOutcome.Refused}
     */
    JobsOutcome recommendJobs(
            String primaryRole,
            String seniority,
            List<String> topSkills,
            String location,
            String lang);

    sealed interface EvalOutcome permits EvalOutcome.Report, EvalOutcome.Refused {
        record Report(String json) implements EvalOutcome {
        }

        record Refused(RefusalKind kind, String detail) implements EvalOutcome {
        }
    }

    sealed interface JobsOutcome permits JobsOutcome.Found, JobsOutcome.Refused {
        record Found(String json) implements JobsOutcome {
        }

        record Refused(RefusalKind kind) implements JobsOutcome {
        }
    }

    enum RefusalKind {
        NOT_A_CV, INVALID_JD, BLOCKED, BUSY, UNAVAILABLE
    }
}
