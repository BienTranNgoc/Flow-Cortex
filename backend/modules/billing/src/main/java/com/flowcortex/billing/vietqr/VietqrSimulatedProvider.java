package com.flowcortex.billing.vietqr;

import com.flowcortex.billing.payment.PaymentProviderEvent;
import com.flowcortex.billing.payment.PaymentProviderEvent.Kind;
import com.flowcortex.billing.payment.PaymentProviderEvent.Reference;
import com.flowcortex.billing.provider.CallbackVerification;
import com.flowcortex.billing.provider.InitiatePayment;
import com.flowcortex.billing.provider.PaymentInstrument;
import com.flowcortex.billing.provider.PaymentOperationRefusedException;
import com.flowcortex.billing.provider.PaymentProvider;
import com.flowcortex.billing.provider.ProviderCallOutcome;
import com.flowcortex.billing.provider.QueryRefund;
import com.flowcortex.billing.provider.QueryTransaction;
import com.flowcortex.billing.provider.Refund;
import com.flowcortex.billing.provider.RefundQueryOutcome;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * There is no bank behind this provider, so what it answers is our own record of the order. It only answers
 * queries: nothing is initiated or refunded, and no callback reaches it from outside.
 */
class VietqrSimulatedProvider implements PaymentProvider {

    static final String KEY = "vietqr";

    private final VietqrOrderRepository orders;
    private final Clock clock;

    VietqrSimulatedProvider(VietqrOrderRepository orders, Clock clock) {
        this.orders = orders;
        this.clock = clock;
    }

    @Override
    public String key() {
        return KEY;
    }

    @Override
    public Set<PaymentInstrument> offeredInstruments() {
        return Set.of();
    }

    @Override
    public ProviderCallOutcome queryTransaction(QueryTransaction operation) {
        VietqrOrder order = orders.findByOrderRef(operation.orderRef()).orElseThrow(
                () -> new PaymentOperationRefusedException(PaymentOperationRefusedException.Reason.INVALID_REFERENCE));
        Instant now = clock.instant();
        PaymentProviderEvent answer = switch (order.shownStatus(now)) {
            case "succeeded" -> event(order.orderRef(), operation.requestRef(), "paid", order.amountVnd(),
                    order.providerStatusAt(), order.providerTransactionId(), now);
            // No time is stated: expiry is our clock, and a notice the bank timed earlier must still apply.
            case "expired" -> event(order.orderRef(), operation.requestRef(), "expired", null, null, null, now);
            default -> event(order.orderRef(), operation.requestRef(), "pending", null, null, null, now);
        };
        return new ProviderCallOutcome(answer, JsonNodeFactory.instance.objectNode());
    }

    /** The answer to a question about an order, as the applier reads it. */
    static PaymentProviderEvent event(String orderRef, String requestRef, String resultCode, Long amountVnd,
            Instant providerTimestamp, String providerTransactionId, Instant now) {
        return new PaymentProviderEvent("1", KEY, Kind.TRANSACTION_QUERY,
                new Reference(orderRef, requestRef, providerTransactionId), resultCode, null, amountVnd,
                providerTimestamp, null, now);
    }

    @Override
    public ProviderCallOutcome initiatePayment(InitiatePayment operation) {
        throw notSupported();
    }

    @Override
    public ProviderCallOutcome refund(Refund operation) {
        throw notSupported();
    }

    @Override
    public RefundQueryOutcome queryRefund(QueryRefund operation) {
        throw notSupported();
    }

    @Override
    public CallbackVerification verifyCallback(byte[] rawBody) {
        return new CallbackVerification.Rejected(PaymentOperationRefusedException.Reason.NOT_SUPPORTED.value(), null);
    }

    private static PaymentOperationRefusedException notSupported() {
        return new PaymentOperationRefusedException(PaymentOperationRefusedException.Reason.NOT_SUPPORTED);
    }
}
