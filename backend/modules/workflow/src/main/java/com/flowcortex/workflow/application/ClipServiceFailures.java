package com.flowcortex.workflow.application;

import java.util.Set;

/**
 * Step failure codes that are the service's fault, not the member's: a run that ended on one of them does not use up a
 * place of the daily clip allowance. Held to {@code contracts/step-failure-taxonomy.json} by a test: every code whose
 * source is {@code provider} is listed, and none whose source is {@code user}.
 */
final class ClipServiceFailures {

    static final Set<String> CODES = Set.of(
            "image_refused", "provider_request_failed", "provider_response_invalid", "provider_capability_unavailable",
            "provider_unavailable", "translation_invalid", "connector_upstream_error", "connector_upstream_unavailable",
            "connector_refused", "provider_quota_exceeded", "connector_rate_limited", "delivery_unclear",
            "provider_timeout", "provider_no_capacity", "provider_busy", "run_timeout", "queue_timeout", "lease_expired");

    private ClipServiceFailures() {
    }
}
