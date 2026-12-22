package com.flowcortex.billing.checkout;

import com.flowcortex.billing.ledger.MoneyStatus;

/** Where an order stands for the member who opened it. */
public enum CheckoutState {
    WAITING,
    PAID,
    FAILED,
    CANCELLED,
    EXPIRED,
    REFUNDED;

    private static final String CANCELLED_BY_PAYER = "cancelled";

    /**
     * @param resultCode the provider's code behind the status, or null
     * @param pastExpiry whether the time to pay is over with no provider answer left to apply
     */
    static CheckoutState of(MoneyStatus status, String resultCode, boolean pastExpiry) {
        return switch (status) {
            case PENDING -> pastExpiry ? EXPIRED : WAITING;
            case SUCCEEDED, PARTIALLY_REFUNDED -> PAID;
            case FAILED -> CANCELLED_BY_PAYER.equals(resultCode) ? CANCELLED : FAILED;
            case EXPIRED -> EXPIRED;
            case REFUNDED, DISPUTED -> REFUNDED;
        };
    }
}
