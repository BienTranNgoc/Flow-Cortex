package com.flowcortex.billing.checkout;

import com.flowcortex.billing.ledger.MoneyStatus;

/** Where an order stands for the member who opened it. */
public enum CheckoutState {
    WAITING,
    PAID,
    FAILED,
    CANCELLED,
    EXPIRED,
    REFUNDED,
    /** Money moved for the order out of turn; no credit is added and a person decides. */
    HELD,
    /** A held order whose money went back; no credit was added, so none is taken. */
    HELD_REFUNDED;

    private static final String CANCELLED_BY_PAYER = "cancelled";

    /**
     * @param resultCode the provider's code behind the status, or null
     * @param pastExpiry whether the time to pay is over with no provider answer left to apply
     * @param withdrawn whether the order was closed before any money arrived
     * @param held whether a person decides about the order's money
     */
    static CheckoutState of(MoneyStatus status, String resultCode, boolean pastExpiry, boolean withdrawn,
            boolean held) {
        if (held) {
            return status == MoneyStatus.REFUNDED || status == MoneyStatus.DISPUTED ? HELD_REFUNDED : HELD;
        }
        return switch (status) {
            case PENDING -> pastExpiry || withdrawn ? EXPIRED : WAITING;
            case SUCCEEDED, PARTIALLY_REFUNDED -> PAID;
            case FAILED -> CANCELLED_BY_PAYER.equals(resultCode) ? CANCELLED : FAILED;
            case EXPIRED -> EXPIRED;
            case REFUNDED, DISPUTED -> REFUNDED;
        };
    }
}
