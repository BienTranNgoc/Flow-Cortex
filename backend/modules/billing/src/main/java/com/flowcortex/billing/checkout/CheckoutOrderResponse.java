package com.flowcortex.billing.checkout;

import com.flowcortex.billing.testgateway.TestGateway;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;

/**
 * An order as its member sees it. {@code payUrl} is set only while the order waits for a payment; a path that
 * starts with {@code /} is a page of the member app. {@code credited} turns true once the credit is in the wallet
 * (or, for a refunded order, taken back). {@code testPayment} marks an order no real money moves for.
 */
public record CheckoutOrderResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID transactionId,
        @Schema(requiredMode = RequiredMode.REQUIRED) String orderRef,
        @Schema(requiredMode = RequiredMode.REQUIRED) String packageId,
        @Schema(requiredMode = RequiredMode.REQUIRED) String description,
        @Schema(requiredMode = RequiredMode.REQUIRED) long amountVnd,
        @Schema(requiredMode = RequiredMode.REQUIRED) long credits,
        @Schema(requiredMode = RequiredMode.REQUIRED) CheckoutState state,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean credited,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean testPayment,
        @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String payUrl,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant openedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant expiresAt) {

    static CheckoutOrderResponse from(CheckoutOrder order) {
        return new CheckoutOrderResponse(order.transactionId(), order.orderRef(), order.itemRef(),
                order.description(), order.amountVnd(), order.credits(), order.state(), order.credited(),
                TestGateway.KEY.equals(order.provider()),
                order.state() == CheckoutState.WAITING ? order.payUrl() : null, order.openedAt(), order.expiresAt());
    }
}
