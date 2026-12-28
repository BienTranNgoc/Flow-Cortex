package com.flowcortex.billing.vietqr;

import com.flowcortex.billing.ledger.OrderTiming;
import java.time.Instant;
import java.util.UUID;

/**
 * A stored order: a {@code vietqr} payment with its terms. {@code itemRef} is {@code topup:<package>} or
 * {@code <tier>:monthly} by {@code kind}, or {@code <tier>:monthly-next} for a plan bought for the next period.
 */
record VietqrOrder(
        UUID id,
        String kind,
        String itemRef,
        String description,
        long amountVnd,
        long credits,
        String status,
        String orderRef,
        String requestRef,
        String transferCode,
        Instant expiresAt,
        Instant providerStatusAt,
        Instant succeededAt,
        String providerTransactionId) {

    static final String ITEM_PREFIX = "topup:";
    static final String PLAN_KIND = "plan_purchase";
    static final String PLAN_SUFFIX = ":monthly";
    static final String NEXT_PLAN_SUFFIX = ":monthly-next";

    /** The stored status, except that an unpaid order is expired from its expiry time on. */
    String shownStatus(Instant now) {
        return OrderTiming.shownStatus(status, expiresAt, now);
    }

    boolean paidLate() {
        return OrderTiming.paidLate(providerStatusAt, succeededAt, expiresAt);
    }

    boolean plan() {
        return PLAN_KIND.equals(kind);
    }

    /** Null for a plan order. */
    String packageId() {
        return plan() ? null : itemRef.substring(ITEM_PREFIX.length());
    }

    /** The tier of a plan order. */
    String tierId() {
        return itemRef.substring(0, itemRef.indexOf(':'));
    }
}
