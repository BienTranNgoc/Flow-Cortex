package com.flowcortex.billing.vietqr;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.flowcortex.billing.plan.PlanTimeSkip;

/** Where the test skip moves the member's running period. */
enum SkipTarget {
    @JsonProperty("renewal_window") RENEWAL_WINDOW(PlanTimeSkip.Target.RENEWAL_WINDOW),
    @JsonProperty("period_end") PERIOD_END(PlanTimeSkip.Target.PERIOD_END);

    private final PlanTimeSkip.Target target;

    SkipTarget(PlanTimeSkip.Target target) {
        this.target = target;
    }

    PlanTimeSkip.Target target() {
        return target;
    }
}
