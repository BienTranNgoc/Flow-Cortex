package com.flowcortex.credit.application;

import com.flowcortex.billing.api.PlanTimeSkippedEvent;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** A skip of plan time reaching the wallet at once, without waiting for the job. */
@Component
class PlanTimeSkippedListener {

    private final PlanCredits credits;

    PlanTimeSkippedListener(PlanCredits credits) {
        this.credits = credits;
    }

    @ApplicationModuleListener
    void on(PlanTimeSkippedEvent event) {
        credits.catchUp(event.userId(), event.skippedAt());
    }
}
