package com.flowcortex.credit.application;

import com.flowcortex.billing.api.PlanStartedEvent;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** A started plan reaching the wallet. */
@Component
class PlanStartedListener {

    private final PlanCredits credits;

    PlanStartedListener(PlanCredits credits) {
        this.credits = credits;
    }

    @ApplicationModuleListener
    void on(PlanStartedEvent event) {
        credits.grant(event.paymentId(), event.userId(), event.credits(), event.previousPaymentId());
    }
}
