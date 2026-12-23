package com.flowcortex.credit.application;

import com.flowcortex.billing.api.PaymentStatusChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Settles checkout orders. An event that states its credits is a VietQR top-up, which {@link TopupCreditListener}
 * alone credits. A failed delivery stays in the publication registry and is retried; {@link PaidTopupReconcileJob}
 * is the backstop.
 */
@Component
class PaidTopupListener {

    private static final Logger LOG = LoggerFactory.getLogger(PaidTopupListener.class);

    private final CreditPurchases purchases;

    PaidTopupListener(CreditPurchases purchases) {
        this.purchases = purchases;
    }

    @ApplicationModuleListener
    void on(PaymentStatusChangedEvent event) {
        if (!"topup".equals(event.kind()) || event.credits() != null) {
            return;
        }
        if (!purchases.settle(event.transactionId()) && "succeeded".equals(event.toStatus())) {
            LOG.error("Credits: outcome=purchase_without_open_order payment={} userId={}; no credit was added",
                    event.transactionId(), event.userId());
        }
    }
}
