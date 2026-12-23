package com.flowcortex.billing.checkout;

import java.time.Instant;
import java.util.UUID;

/**
 * One order with its payment as they stand now.
 *
 * @param itemRef the top-up package id
 * @param payUrl where the payer pays; null until the gateway accepted the order
 * @param credited whether the credit effect of the current status is done
 */
public record CheckoutOrder(UUID transactionId, String orderRef, String requestRef, String itemRef,
        String description, long amountVnd, long credits, String provider, CheckoutState state, String payUrl,
        Instant openedAt, Instant expiresAt, boolean credited) {
}
