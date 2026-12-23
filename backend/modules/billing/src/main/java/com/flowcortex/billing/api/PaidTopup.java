package com.flowcortex.billing.api;

import java.util.UUID;

/**
 * A top-up whose money reached us, as it stands now.
 *
 * @param credits what the member bought, pinned when the order was opened
 * @param status the payment's money status (wire value); hand it back to {@link PaidTopups#markFulfilled}
 * @param reversed whether the whole payment was given back or disputed since
 */
public record PaidTopup(UUID transactionId, UUID userId, long credits, String status, boolean reversed) {
}
