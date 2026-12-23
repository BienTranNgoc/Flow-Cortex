package com.flowcortex.billing.vietqr;

import com.flowcortex.billing.ledger.LedgerApplier;
import com.flowcortex.billing.payment.PaymentProviderEvent;
import com.flowcortex.billing.payment.PaymentProviderEvent.Kind;
import com.flowcortex.billing.payment.PaymentProviderEvent.Reference;
import com.flowcortex.billing.webhook.PaymentWebhookEventRepository;
import com.flowcortex.billing.webhook.PaymentWebhookEventRepository.InsertResult;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Takes a bank notice in, whoever sent it: matches it by its content, stores it in the callback inbox and has
 * the ledger apply it at once. It runs outside any transaction, so the notice is committed before the ledger
 * looks for it; the timed applier picks up whatever this pass leaves.
 */
@Service
public class NoticeIntake {

    private final VietqrOrderRepository orders;
    private final PaymentWebhookEventRepository inbox;
    private final LedgerApplier applier;
    private final Clock clock;

    NoticeIntake(VietqrOrderRepository orders, PaymentWebhookEventRepository inbox, LedgerApplier applier,
            Clock clock) {
        this.orders = orders;
        this.inbox = inbox;
        this.applier = applier;
        this.clock = clock;
    }

    public NoticeOutcome receive(byte[] raw, String sourceAddress) {
        Instant now = clock.instant();
        Optional<BankNotice> read = BankNotice.parse(raw);
        Optional<VietqrOrder> matched = read.flatMap(notice -> notice.match(orders::findByTransferCodes));
        if (matched.isEmpty()) {
            inbox.insertRejected(VietqrSimulatedProvider.KEY, read.map(BankNotice::transactionId).orElse("unknown"),
                    read.isPresent() ? "no_matching_order" : "unreadable_notice", raw, sourceAddress, now);
            return NoticeOutcome.NOT_MATCHED;
        }
        BankNotice notice = read.orElseThrow();
        VietqrOrder order = matched.orElseThrow();
        InsertResult stored = inbox.insertAccepted(VietqrSimulatedProvider.KEY, notice.transactionId(),
                new PaymentProviderEvent("1", VietqrSimulatedProvider.KEY, Kind.INBOUND_PAYMENT_CALLBACK,
                        new Reference(order.orderRef(), order.requestRef(), notice.transactionId()), "paid", null,
                        notice.amountVnd(), notice.paidAt(), null, now),
                raw, sourceAddress, now);
        applier.applyPending();
        return orders.decision(notice.transactionId())
                .map(decision -> outcome(decision, stored))
                .orElse(NoticeOutcome.PENDING);
    }

    private static NoticeOutcome outcome(VietqrOrderRepository.DecidedNotice decision, InsertResult stored) {
        if (stored == InsertResult.DUPLICATE) {
            return NoticeOutcome.ALREADY_PROCESSED;
        }
        if ("applied".equals(decision.outcome())) {
            return NoticeOutcome.PAID;
        }
        // Only a paid notice gives a payment here a bank time, so an older one means it is paid already.
        return switch (decision.reason()) {
            case "already_in_state", "stale_event" -> NoticeOutcome.ALREADY_PAID;
            case "amount_mismatch" -> NoticeOutcome.AMOUNT_MISMATCH;
            default -> NoticeOutcome.PENDING;
        };
    }
}
