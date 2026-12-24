package com.flowcortex.credit.application;

import com.flowcortex.billing.api.PaymentStatusChangedEvent;
import com.flowcortex.credit.infrastructure.CreditLedgerRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * A paid top-up adds its credits to the member's wallet, whatever the credits switch says. A redelivered
 * event changes nothing: the ledger allows one top-up entry per payment.
 */
@Component
class TopupCreditListener {

    private static final Logger LOG = LoggerFactory.getLogger(TopupCreditListener.class);

    private final CreditLedgerRepository ledger;
    private final Clock clock;

    TopupCreditListener(CreditLedgerRepository ledger, Clock clock) {
        this.ledger = ledger;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void on(PaymentStatusChangedEvent event) {
        if (!"topup".equals(event.kind()) || !"succeeded".equals(event.toStatus())) {
            return;
        }
        if (event.credits() == null) {
            LOG.error("Credits: outcome=topup_without_credits userId={} paymentId={}; no credit was added",
                    event.userId(), event.transactionId());
            return;
        }
        boolean added = ledger.topup(UUID.randomUUID(), event.userId(), event.transactionId(), event.credits(),
                Instant.now(clock)) == 1;
        LOG.info("Credits: outcome={} userId={} paymentId={} amount={}", added ? "topup" : "topup_duplicate",
                event.userId(), event.transactionId(), event.credits());
    }
}
