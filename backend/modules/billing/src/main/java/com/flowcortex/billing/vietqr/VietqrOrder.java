package com.flowcortex.billing.vietqr;

import com.flowcortex.billing.ledger.OrderTiming;
import java.time.Instant;
import java.util.UUID;

/** A stored top-up order: a {@code vietqr} payment with its terms. */
record VietqrOrder(
        UUID id,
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

    /** The stored status, except that an unpaid order is expired from its expiry time on. */
    String shownStatus(Instant now) {
        return OrderTiming.shownStatus(status, expiresAt, now);
    }

    boolean paidLate() {
        return OrderTiming.paidLate(providerStatusAt, succeededAt, expiresAt);
    }

    String packageId() {
        return itemRef.substring(ITEM_PREFIX.length());
    }
}
