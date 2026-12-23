package com.flowcortex.billing.ledger;

import java.time.Instant;

/** How a payment with an expiry reads to its member, so every reader agrees. */
public final class OrderTiming {

    private OrderTiming() {
    }

    /** The stored status, except that an unpaid order is expired from its expiry time on. */
    public static String shownStatus(String status, Instant expiresAt, Instant now) {
        return "pending".equals(status) && expiresAt != null && !now.isBefore(expiresAt) ? "expired" : status;
    }

    /** Paid by the bank's time, or ours when it stated none, after the order had closed. */
    public static boolean paidLate(Instant providerStatusAt, Instant succeededAt, Instant expiresAt) {
        if (succeededAt == null || expiresAt == null) {
            return false;
        }
        return (providerStatusAt == null ? succeededAt : providerStatusAt).isAfter(expiresAt);
    }
}
