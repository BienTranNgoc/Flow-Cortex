package com.flowcortex.billing.vietqr;

import com.flowcortex.billing.region.PaymentsRegionGated;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.security.Principal;
import java.util.UUID;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.LocaleResolver;

/**
 * The member's top-up orders. The routes exist whatever the switch says, so the published API does not depend
 * on it, and answer 503 while it is off. Every read is filtered by the caller.
 */
@RestController
@RequestMapping("/api/v1/billing/topups")
class TopupOrdersController {

    private static final String PROBLEM = MediaType.APPLICATION_PROBLEM_JSON_VALUE;

    private final TopupOrders orders;
    private final MessageSource messages;
    private final LocaleResolver localeResolver;
    private final SimulatedBank bank;

    TopupOrdersController(TopupOrders orders, SimulatedBank bank, MessageSource messages,
            LocaleResolver localeResolver) {
        this.orders = orders;
        this.bank = bank;
        this.messages = messages;
        this.localeResolver = localeResolver;
    }

    /** The price and the credits come from the catalogue; anything else the body carries is ignored. */
    record OpenTopupRequest(
            @NotBlank String packageId,
            @Schema(nullable = true) String replaceOrderId) {
    }

    @Operation(operationId = "openTopupOrder", summary = "Open a top-up order for a package on sale",
            description = "Returns the open order of the same package when there is one. An open order of another"
                    + " package is replaced only when replaceOrderId names it.")
    @ApiResponse(responseCode = "200", description = "The open order")
    @ApiResponse(responseCode = "401", description = "Not signed in", content = @Content)
    @ApiResponse(responseCode = "403", description = "Payments are not available in the caller's region",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such package on sale (code topup_package_not_found)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Another order is open (code open_order_exists, with orderId,"
            + " description, amount and expiresAt), or no paid plan is running (code topup_requires_active_plan)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Switched off",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @PaymentsRegionGated
    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    TopupOrderResponse open(Principal principal, @Valid @RequestBody OpenTopupRequest body,
            HttpServletRequest request) {
        orders.requireOn(caller(principal));
        return view(orders.open(caller(principal), body.packageId(), body.replaceOrderId()), request);
    }

    @Operation(operationId = "getTopupOrder", summary = "Read one of the member's top-up orders")
    @ApiResponse(responseCode = "200", description = "The order")
    @ApiResponse(responseCode = "401", description = "Not signed in", content = @Content)
    @ApiResponse(responseCode = "404", description = "Not the member's order (code topup_order_not_found)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Switched off",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping(value = "/{orderId}", produces = MediaType.APPLICATION_JSON_VALUE)
    TopupOrderResponse read(Principal principal, @PathVariable String orderId, HttpServletRequest request) {
        orders.requireOn(caller(principal));
        return view(orders.find(caller(principal), orderId), request);
    }

    record SimulateNoticeRequest(@NotNull SimulatedNoticeKind kind) {
    }

    @Operation(operationId = "simulateTopupNotice", summary = "Send a simulated bank notice for the member's order",
            description = "The notice takes the path of a real callback; outcome says what it came to.")
    @ApiResponse(responseCode = "200", description = "The order after the notice, with its outcome")
    @ApiResponse(responseCode = "401", description = "Not signed in", content = @Content)
    @ApiResponse(responseCode = "404", description = "Not the member's order (code topup_order_not_found)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Nothing to send again (code no_notice_to_resend)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Switched off",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/{orderId}/simulated-notices", produces = MediaType.APPLICATION_JSON_VALUE)
    SimulatedNoticeResponse simulate(Principal principal, @PathVariable String orderId,
            @Valid @RequestBody SimulateNoticeRequest body, HttpServletRequest request) {
        orders.requireOn(caller(principal));
        UUID member = caller(principal);
        NoticeOutcome outcome =
                bank.send(orders.find(member, orderId), body.kind(), request.getRemoteAddr());
        return new SimulatedNoticeResponse(view(orders.find(member, orderId), request), outcome);
    }

    private TopupOrderResponse view(VietqrOrder order, HttpServletRequest request) {
        return orders.view(order, messages.getMessage("billing.topupTestBank", null,
                localeResolver.resolveLocale(request)));
    }

    private static UUID caller(Principal principal) {
        return UUID.fromString(principal.getName());
    }
}
