package com.flowcortex.billing.vietqr;

import java.time.Instant;

/** The running plan is the one asked for, or higher, so no order is opened for it. */
class PlanRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final boolean samePlan;
    private final String planId;
    private final transient Instant endsAt;

    PlanRefusedException(boolean samePlan, String planId, Instant endsAt) {
        super(samePlan ? "the plan is already running" : "a higher plan is running");
        this.samePlan = samePlan;
        this.planId = planId;
        this.endsAt = endsAt;
    }

    boolean samePlan() {
        return samePlan;
    }

    /** The running plan. */
    String planId() {
        return planId;
    }

    /** When the running period ends. */
    Instant endsAt() {
        return endsAt;
    }
}
