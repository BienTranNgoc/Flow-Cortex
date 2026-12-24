package com.flowcortex.billing.vietqr;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.flowcortex.billing.plan.PlanPeriodRepository;
import com.flowcortex.billing.region.PaymentsRegionGated;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.security.Principal;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.LocaleResolver;

/**
 * The member's plan orders and running plan. An order opened here is read and paid at the top-up order routes.
 * Both answer 503 while the simulation is off or not open to the member.
 */
@RestController
@RequestMapping("/api/v1/billing")
class PlanOrdersController {

    private static final String PROBLEM = MediaType.APPLICATION_PROBLEM_JSON_VALUE;

    private final TopupOrders orders;
    private final PlanPeriodRepository periods;
    private final MessageSource messages;
    private final LocaleResolver localeResolver;
    private final Clock clock;

    PlanOrdersController(TopupOrders orders, PlanPeriodRepository periods, MessageSource messages,
            LocaleResolver localeResolver, Clock clock) {
        this.orders = orders;
        this.periods = periods;
        this.messages = messages;
        this.localeResolver = localeResolver;
        this.clock = clock;
    }

    /** The price and the credits come from the catalogue. */
    record OpenPlanOrderRequest(
            @NotBlank String planId,
            @Schema(nullable = true) String replaceOrderId) {
    }

    record RunningPlanResponse(@Schema(requiredMode = REQUIRED, types = {"object", "null"}) RunningPlan plan) {
    }

    record RunningPlan(
            @Schema(requiredMode = REQUIRED) String planId,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String nameEn,
            @Schema(requiredMode = REQUIRED) Instant startedAt,
            @Schema(requiredMode = REQUIRED) Instant endsAt) {
    }

    @Operation(operationId = "openPlanOrder", summary = "Open an order for a month of a paid plan")
    @ApiResponse(responseCode = "200", description = "The open order")
    @ApiResponse(responseCode = "401", description = "Not signed in", content = @Content)
    @ApiResponse(responseCode = "403", description = "Payments are not available in the caller's region",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such paid plan on sale (code plan_not_found)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Another order is open (code open_order_exists), or the plan"
            + " running is the same (code plan_already_active) or higher (code plan_change_not_allowed), with its"
            + " planId and endsAt",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Switched off",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @PaymentsRegionGated
    @PostMapping(value = "/plan-orders", produces = MediaType.APPLICATION_JSON_VALUE)
    TopupOrderResponse open(Principal principal, @Valid @RequestBody OpenPlanOrderRequest body,
            HttpServletRequest request) {
        orders.requireOn(caller(principal));
        VietqrOrder order = orders.openPlan(caller(principal), body.planId(), body.replaceOrderId());
        return orders.view(order, messages.getMessage("billing.topupTestBank", null,
                localeResolver.resolveLocale(request)));
    }

    @Operation(operationId = "getRunningPlan", summary = "Read the member's running paid plan")
    @ApiResponse(responseCode = "200", description = "The running plan, or null")
    @ApiResponse(responseCode = "401", description = "Not signed in", content = @Content)
    @ApiResponse(responseCode = "503", description = "Switched off",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping(value = "/plan", produces = MediaType.APPLICATION_JSON_VALUE)
    RunningPlanResponse running(Principal principal) {
        orders.requireOn(caller(principal));
        return new RunningPlanResponse(periods.running(caller(principal), clock.instant())
                .map(p -> new RunningPlan(p.tierId(), p.name(), p.nameEn(), p.startedAt(), p.endsAt()))
                .orElse(null));
    }

    private static UUID caller(Principal principal) {
        return UUID.fromString(principal.getName());
    }
}
