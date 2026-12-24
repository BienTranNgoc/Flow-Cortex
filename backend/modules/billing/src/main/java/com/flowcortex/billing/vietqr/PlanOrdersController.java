package com.flowcortex.billing.vietqr;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.flowcortex.billing.plan.PlanPeriodRepository;
import com.flowcortex.billing.plan.PlanPeriodRepository.Period;
import com.flowcortex.billing.plan.PlanTimeSkip;
import com.flowcortex.billing.plan.RenewalWindow;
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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
 * The member's plan orders and plan periods. An order opened here is read and paid at the top-up order routes.
 * All answer 503 while the simulation is off.
 */
@RestController
@RequestMapping("/api/v1/billing")
class PlanOrdersController {

    private static final String PROBLEM = MediaType.APPLICATION_PROBLEM_JSON_VALUE;
    private static final Duration ENDED_NOTICE = Duration.ofDays(30);

    private final TopupOrders orders;
    private final PlanPeriodRepository periods;
    private final PlanTimeSkip timeSkip;
    private final MessageSource messages;
    private final LocaleResolver localeResolver;
    private final Clock clock;

    PlanOrdersController(TopupOrders orders, PlanPeriodRepository periods, PlanTimeSkip timeSkip,
            MessageSource messages, LocaleResolver localeResolver, Clock clock) {
        this.orders = orders;
        this.periods = periods;
        this.timeSkip = timeSkip;
        this.messages = messages;
        this.localeResolver = localeResolver;
        this.clock = clock;
    }

    /** The price and the credits come from the catalogue. */
    record OpenPlanOrderRequest(
            @NotBlank String planId,
            @Schema(nullable = true) String replaceOrderId,
            @Schema(defaultValue = "false") Boolean forNextPeriod) {
    }

    /**
     * The running plan, the next one waiting for it, and, only without a running plan, the one that ended within
     * the last 30 days.
     */
    record RunningPlanResponse(
            @Schema(requiredMode = REQUIRED, types = {"object", "null"}) RunningPlan plan,
            @Schema(requiredMode = REQUIRED, types = {"object", "null"}) NextPlan next,
            @Schema(requiredMode = REQUIRED, types = {"object", "null"}) EndedPlan ended) {
    }

    /** {@code boughtAhead} says the period was paid before it started. */
    record RunningPlan(
            @Schema(requiredMode = REQUIRED) String planId,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String nameEn,
            @Schema(requiredMode = REQUIRED) Instant startedAt,
            @Schema(requiredMode = REQUIRED) Instant endsAt,
            @Schema(requiredMode = REQUIRED) UUID paymentId,
            @Schema(requiredMode = REQUIRED) Instant renewalOpensAt,
            @Schema(requiredMode = REQUIRED) boolean boughtAhead) {
    }

    record NextPlan(
            @Schema(requiredMode = REQUIRED) String planId,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String nameEn,
            @Schema(requiredMode = REQUIRED) Instant startsAt,
            @Schema(requiredMode = REQUIRED) Instant endsAt) {
    }

    record EndedPlan(
            @Schema(requiredMode = REQUIRED) UUID periodId,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String nameEn,
            @Schema(requiredMode = REQUIRED) Instant endedAt) {
    }

    record SkipPlanTimeRequest(@NotNull SkipTarget to) {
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
            + " planId, endsAt and renewalOpensAt, or a next plan is waiting (code next_plan_waiting, with planId,"
            + " name, nameEn and startsAt), or for the next period no plan is running (code no_running_plan) or its"
            + " last days have not begun (code renewal_not_open, with opensAt and endsAt)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Switched off",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @PaymentsRegionGated
    @PostMapping(value = "/plan-orders", produces = MediaType.APPLICATION_JSON_VALUE)
    TopupOrderResponse open(Principal principal, @Valid @RequestBody OpenPlanOrderRequest body,
            HttpServletRequest request) {
        orders.requireOn();
        VietqrOrder order = orders.openPlan(caller(principal), body.planId(),
                Boolean.TRUE.equals(body.forNextPeriod()), body.replaceOrderId());
        return orders.view(order, messages.getMessage("billing.topupTestBank", null,
                localeResolver.resolveLocale(request)));
    }

    @Operation(operationId = "getRunningPlan", summary = "Read the member's running paid plan")
    @ApiResponse(responseCode = "200", description = "The running, waiting and ended plan, each or null")
    @ApiResponse(responseCode = "401", description = "Not signed in", content = @Content)
    @ApiResponse(responseCode = "503", description = "Switched off",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping(value = "/plan", produces = MediaType.APPLICATION_JSON_VALUE)
    RunningPlanResponse running(Principal principal) {
        orders.requireOn();
        return plansOf(caller(principal));
    }

    @Operation(operationId = "skipPlanTime", summary = "Move the member's own plan dates earlier, to try them",
            description = "For testing the simulated payment: moves the running period, and the next one with it,"
                    + " to the start of its last seven days or to its end.")
    @ApiResponse(responseCode = "200", description = "The plans after the move")
    @ApiResponse(responseCode = "401", description = "Not signed in", content = @Content)
    @ApiResponse(responseCode = "409", description = "No plan is running (code no_running_plan), or its last seven"
            + " days have begun already (code already_in_renewal_window)",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Switched off",
            content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/plan/simulated-time", produces = MediaType.APPLICATION_JSON_VALUE)
    RunningPlanResponse skip(Principal principal, @Valid @RequestBody SkipPlanTimeRequest body) {
        orders.requireOn();
        UUID member = caller(principal);
        PlanTimeSkip.Result result = timeSkip.skip(member, body.to().target());
        if (result == PlanTimeSkip.Result.NO_RUNNING_PLAN) {
            throw new PlanRefusedException(PlanRefusedException.Reason.NO_RUNNING_PLAN);
        }
        if (result == PlanTimeSkip.Result.ALREADY_IN_RENEWAL_WINDOW) {
            throw new PlanRefusedException(PlanRefusedException.Reason.ALREADY_IN_RENEWAL_WINDOW);
        }
        return plansOf(member);
    }

    private RunningPlanResponse plansOf(UUID member) {
        Instant now = clock.instant();
        List<Period> unended = periods.unended(member, now);
        if (unended.isEmpty()) {
            EndedPlan ended = periods.ended(member, now)
                    .filter(p -> now.isBefore(p.endsAt().plus(ENDED_NOTICE)))
                    .map(p -> new EndedPlan(p.id(), p.name(), p.nameEn(), p.endsAt()))
                    .orElse(null);
            return new RunningPlanResponse(null, null, ended);
        }
        Period running = unended.getFirst();
        NextPlan next = unended.stream().skip(1).findFirst()
                .map(p -> new NextPlan(p.tierId(), p.name(), p.nameEn(), p.startedAt(), p.endsAt()))
                .orElse(null);
        return new RunningPlanResponse(new RunningPlan(running.tierId(), running.name(), running.nameEn(),
                running.startedAt(), running.endsAt(), running.paymentId(), RenewalWindow.opensAt(running.endsAt()),
                running.boughtAhead()), next, null);
    }

    private static UUID caller(Principal principal) {
        return UUID.fromString(principal.getName());
    }
}
