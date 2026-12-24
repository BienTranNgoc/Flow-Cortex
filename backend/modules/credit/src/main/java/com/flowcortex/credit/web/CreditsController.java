package com.flowcortex.credit.web;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.application.CreditLedgerPages;
import com.flowcortex.credit.application.PlanCredits;
import com.flowcortex.credit.domain.LedgerEntryType;
import com.flowcortex.credit.domain.LedgerLine;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Grant;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Wallet;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.UserDirectory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/credits} — the caller's own balance and ledger; 503 while credits are switched off. */
@RestController
@RequestMapping("/api/v1/credits")
class CreditsController {

    static final String DEFAULT_LIMIT = "50";
    static final int MAX_LIMIT = 100;

    private final CreditAccounts creditAccounts;
    private final CreditLedgerPages ledger;
    private final PlanCredits planCredits;
    private final UserDirectory userDirectory;

    CreditsController(CreditAccounts creditAccounts, CreditLedgerPages ledger, PlanCredits planCredits,
            UserDirectory userDirectory) {
        this.creditAccounts = creditAccounts;
        this.ledger = ledger;
        this.planCredits = planCredits;
        this.userDirectory = userDirectory;
    }

    @GetMapping(value = "/balance", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<BalanceResponse> balance(@AuthenticationPrincipal Jwt jwt) {
        UUID userId = caller(jwt);
        Wallet wallet = planCredits.wallet(userId);
        PlanExpiry lastPlanExpiry = planCredits.lastExpiry(userId)
                .map(expiry -> new PlanExpiry(expiry.periodId(), expiry.amount()))
                .orElse(null);
        return ResponseEntity.ok(new BalanceResponse(wallet.balance(), creditAccounts.granted(userId),
                wallet.planBalance(), lastPlanExpiry));
    }

    /** Never says who made an adjustment or why: both are for staff. */
    @Operation(operationId = "listCreditLedger")
    @GetMapping(value = "/ledger", produces = MediaType.APPLICATION_JSON_VALUE)
    CreditLedgerPage ledger(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) LedgerEntryType type,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = DEFAULT_LIMIT) @Min(1) @Max(MAX_LIMIT) int limit) {
        CreditLedgerPages.Page page = ledger.page(caller(jwt),
                new CreditLedgerPages.Query(type, from, to, cursor, limit));
        return new CreditLedgerPage(page.lines().stream().map(CreditLedgerItem::of).toList(), page.nextCursor());
    }

    /** Whether the caller's payment has reached the wallet; a payment that is not theirs reads as not yet. */
    @GetMapping(value = "/topups/{paymentId}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TopupCreditResponse> getTopupCredit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID paymentId) {
        UUID userId = caller(jwt);
        // The entry is read first: once it is there, so is its amount in the balance read after it.
        Grant plan = planCredits.grantOf(userId, paymentId).orElse(null);
        Long amount = plan != null ? Long.valueOf(plan.credits())
                : creditAccounts.toppedUp(userId, paymentId).orElse(null);
        Long carriedOver = plan != null ? Long.valueOf(plan.carried()) : null;
        Long expired = plan != null ? Long.valueOf(plan.expired()) : null;
        return ResponseEntity.ok(new TopupCreditResponse(amount != null, amount, creditAccounts.balance(userId),
                carriedOver, expired));
    }

    private UUID caller(Jwt jwt) {
        requireEnabled(creditAccounts);
        UUID id = UUID.fromString(jwt.getSubject());
        return userDirectory.findById(id)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("user.current.notFound", id)))
                .id();
    }

    static void requireEnabled(CreditAccounts creditAccounts) {
        if (!creditAccounts.enabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("feature.turnedOff"));
        }
    }

    /**
     * {@code planBalance} is the part of {@code balance} that came from a plan. {@code lastPlanExpiry} is what was
     * removed at the end of the newest ended plan period, null while nothing was.
     */
    record BalanceResponse(long balance, long granted, long planBalance,
            @Schema(types = {"object", "null"}) PlanExpiry lastPlanExpiry) {
    }

    record PlanExpiry(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID periodId,
            @Schema(requiredMode = RequiredMode.REQUIRED) long amount) {
    }

    /** {@code amount} is what the entry did to the balance: negative for a charge. */
    record CreditLedgerItem(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) LedgerEntryType type,
            @Schema(requiredMode = RequiredMode.REQUIRED) long amount,
            @Schema(nullable = true) UUID runId,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt) {

        static CreditLedgerItem of(LedgerLine line) {
            return new CreditLedgerItem(line.id(), line.type(), line.amount(), line.runId(), line.createdAt());
        }
    }

    record CreditLedgerPage(
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CreditLedgerItem> items,
            @Schema(nullable = true) String nextCursor) {
    }

    /**
     * {@code amount} is what the payment added, null while {@code credited} is false. {@code carriedOver} is the
     * plan credit a credited plan payment carried over, else null; {@code expired} is the plan credit its grant
     * removed, else null.
     */
    record TopupCreditResponse(boolean credited, Long amount, long balance,
            @Schema(nullable = true) Long carriedOver, @Schema(nullable = true) Long expired) {
    }
}
