package com.flowcortex.billing.checkout;

import com.flowcortex.billing.testgateway.TestGateway;
import com.flowcortex.billing.webhook.PaymentWebhookIngest;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.security.Principal;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The buttons of the test gateway's payment page. The gateway signs an answer and hands it to the callback
 * inbox, so an order moves the way a real provider moves it. 404 wherever the test gateway does not exist.
 */
@RestController
@RequestMapping("/api/v1/billing/test-gateway")
class TestGatewayController {

    private static final String PROBLEM = MediaType.APPLICATION_PROBLEM_JSON_VALUE;
    private static final String SOURCE = "test-gateway";

    private final ObjectProvider<TestGateway> gateway;
    private final Checkouts checkouts;
    private final PaymentWebhookIngest ingest;
    private final Clock clock;

    TestGatewayController(ObjectProvider<TestGateway> gateway, Checkouts checkouts, PaymentWebhookIngest ingest,
            Clock clock) {
        this.gateway = gateway;
        this.checkouts = checkouts;
        this.ingest = ingest;
        this.clock = clock;
    }

    /** What the payer chose on the test page. */
    enum TestPaymentChoice {
        PAY(TestGateway.PAID),
        FAIL(TestGateway.FAILED),
        CANCEL(TestGateway.CANCELLED);

        private final String resultCode;

        TestPaymentChoice(String resultCode) {
            this.resultCode = resultCode;
        }
    }

    record TestPaymentRequest(@NotNull TestPaymentChoice choice) {
    }

    @Operation(operationId = "answerTestPayment", summary = "Pay, fail or cancel an order at the test gateway",
            description = "No real money moves. The first answer to an order counts; the order changes a few seconds"
                    + " later, once the answer is applied.")
    @ApiResponse(responseCode = "200", description = "The answer was taken; the order as it stands now")
    @ApiResponse(responseCode = "401", description = "Not signed in", content = @Content)
    @ApiResponse(responseCode = "404", description = "No test gateway here, or not the member's order"
            + " (code checkout_order_not_found)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "The order no longer waits (code checkout_order_closed)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/orders/{orderRef}/answer", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    CheckoutOrderResponse answer(Principal principal, @PathVariable String orderRef,
            @Valid @RequestBody TestPaymentRequest body) {
        UUID member = UUID.fromString(principal.getName());
        TestGateway present = gateway.getIfAvailable();
        if (present == null) {
            throw new NotFoundException(new LocalizedMessage("billing.checkout.orderNotFound"),
                    Checkouts.ORDER_NOT_FOUND);
        }
        CheckoutOrder order = checkouts.get(member, orderRef);
        if (order.state() != CheckoutState.WAITING) {
            throw new ConflictException(new LocalizedMessage("billing.checkout.orderClosed"),
                    "checkout_order_closed");
        }
        byte[] message = present.signedAnswer(order.orderRef(), order.requestRef(), order.amountVnd(),
                body.choice().resultCode);
        if (ingest.handle(TestGateway.KEY, message, SOURCE, clock.instant()).isError()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("billing.checkout.gatewayUnavailable"));
        }
        return CheckoutOrderResponse.from(checkouts.get(member, orderRef));
    }
}
