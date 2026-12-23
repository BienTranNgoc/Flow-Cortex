package com.flowcortex.billing.checkout;

import com.flowcortex.billing.region.PaymentsRegionGated;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.security.Principal;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A member opens a top-up order and reads where it stands. The caller is the token's subject; another member's
 * order, an unknown one and a malformed reference answer the same 404.
 */
@RestController
@RequestMapping("/api/v1/billing/checkout")
class CheckoutController {

    private static final String PROBLEM = MediaType.APPLICATION_PROBLEM_JSON_VALUE;

    private final Checkouts checkouts;
    private final RateLimiter limiter;

    CheckoutController(Checkouts checkouts, RateLimiters rateLimiters) {
        this.checkouts = checkouts;
        this.limiter = rateLimiters.named(CheckoutConfig.MEMBER_LIMIT);
    }

    /** {@code idempotencyKey} is one per intended purchase, kept across retries. The price is never sent. */
    record TopupCheckoutRequest(@NotNull UUID packageId, @NotNull UUID idempotencyKey) {
    }

    @Operation(operationId = "openTopupCheckout", summary = "Open or continue the order of a top-up package",
            description = "A repeated key answers the order it opened. With a new key, the member's order of the same"
                    + " package that still waits for a payment is continued.")
    @ApiResponse(responseCode = "200", description = "The order; send the payer to payUrl while it is WAITING")
    @ApiResponse(responseCode = "400", description = "A field is missing or malformed",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Not signed in", content = @Content)
    @ApiResponse(responseCode = "403", description = "Payments are not available where the caller is"
            + " (code payments_region_unavailable)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "Package not on sale (code topup_package_not_found)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "The key opened another package's order"
            + " (code idempotency_key_reused)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = "More than 10 attempts in a minute; Retry-After gives the wait",
            content = @Content)
    @ApiResponse(responseCode = "503", description = "Checkout is off, or the gateway does not answer",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @PaymentsRegionGated
    @PostMapping(value = "/topups", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    CheckoutOrderResponse open(Principal principal, @Valid @RequestBody TopupCheckoutRequest body) {
        Optional<Duration> wait = limiter.tryAcquire(principal.getName());
        if (wait.isPresent()) {
            throw new CheckoutRateLimitedException(wait.get());
        }
        return CheckoutOrderResponse.from(
                checkouts.open(UUID.fromString(principal.getName()), body.packageId(), body.idempotencyKey()));
    }

    @Operation(operationId = "getCheckoutOrder", summary = "Read where one of the member's orders stands",
            description = "The only source a result page may trust. It answers while checkout is off too.")
    @ApiResponse(responseCode = "200", description = "The order")
    @ApiResponse(responseCode = "401", description = "Not signed in", content = @Content)
    @ApiResponse(responseCode = "404", description = "Not the member's order (code checkout_order_not_found)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping(value = "/orders/{orderRef}", produces = MediaType.APPLICATION_JSON_VALUE)
    CheckoutOrderResponse get(Principal principal, @PathVariable String orderRef) {
        return CheckoutOrderResponse.from(checkouts.get(UUID.fromString(principal.getName()), orderRef));
    }
}
