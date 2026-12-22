package com.flowcortex.credit.web;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.application.CreditAdjustments;
import com.flowcortex.credit.application.CreditLedgerPages;
import com.flowcortex.credit.domain.CreditAdjustment;
import com.flowcortex.credit.domain.LedgerEntryType;
import com.flowcortex.credit.domain.LedgerLine;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequirePermission;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.shared.web.audit.AdminAudit;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.user.api.UserService;
import com.flowcortex.user.api.UserView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/admin/users/{userId}/credits} — one member's wallet and ledger, and the adjustment that adds or
 * removes credit; 503 while credits are switched off.
 */
@RestController
@RequestMapping("/api/v1/admin/users/{userId}/credits")
class AdminCreditsController {

    private static final int MAX_REASON = 500;

    private final CreditAccounts creditAccounts;
    private final CreditLedgerPages ledger;
    private final CreditAdjustments adjustments;
    private final UserService userService;
    private final UserDirectory userDirectory;

    AdminCreditsController(CreditAccounts creditAccounts, CreditLedgerPages ledger, CreditAdjustments adjustments,
            UserService userService, UserDirectory userDirectory) {
        this.creditAccounts = creditAccounts;
        this.ledger = ledger;
        this.adjustments = adjustments;
        this.userService = userService;
        this.userDirectory = userDirectory;
    }

    @Operation(operationId = "getMemberCredits")
    @RequirePermission(Permission.USER_ACCOUNT_VIEW)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    MemberCredits wallet(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId) {
        requireVisible(jwt, userId);
        return new MemberCredits(creditAccounts.balance(userId), creditAccounts.granted(userId), adjustments.limit());
    }

    @Operation(operationId = "listMemberCreditLedger")
    @RequirePermission(Permission.USER_ACCOUNT_VIEW)
    @GetMapping(value = "/ledger", produces = MediaType.APPLICATION_JSON_VALUE)
    MemberCreditLedgerPage ledger(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RequestParam(required = false) LedgerEntryType type,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = CreditsController.DEFAULT_LIMIT)
            @Min(1) @Max(CreditsController.MAX_LIMIT) int limit) {
        requireVisible(jwt, userId);
        CreditLedgerPages.Page page = ledger.page(userId,
                new CreditLedgerPages.Query(type, from, to, cursor, limit));
        Set<UUID> actors = page.lines().stream().map(LedgerLine::actorId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, String> emails = userDirectory.findEmailsByIds(actors);
        return new MemberCreditLedgerPage(page.lines().stream()
                .map(line -> new MemberCreditLedgerItem(line.id(), line.type(), line.amount(), line.runId(),
                        line.createdAt(), line.reason(), line.actorId() == null ? null : emails.get(line.actorId())))
                .toList(), page.nextCursor());
    }

    @Operation(operationId = "adjustMemberCredits")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "403", description = "forbidden (needs user.account.adjust_credit) or STEP_UP_REQUIRED",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_REUSED",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422",
            description = "CREDIT_ADJUSTMENT_AMOUNT or CREDIT_ADJUSTMENT_BELOW_ZERO (errors.amount), or"
                    + " CREDIT_ADJUSTMENT_UNCONFIRMED",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @AdminAudit(value = "user.adjust_credit", resourceParam = "userId",
            capture = {"amount", "reason", "idempotencyKey"})
    @RequirePermission(Permission.USER_ACCOUNT_ADJUST_CREDIT)
    @PostMapping(value = "/adjustments", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    CreditAdjustmentResult adjust(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @Valid @RequestBody CreditAdjustmentRequest body) {
        requireConfirmed(requireVisible(jwt, userId));
        CreditAdjustment done = adjustments.adjust(UUID.fromString(jwt.getSubject()), userId, body.amount(),
                body.reason(), body.idempotencyKey(), body.stepUpProof());
        return new CreditAdjustmentResult(done.id(), done.amount(), creditAccounts.balance(userId),
                done.createdAt());
    }

    /** An account outside the caller's owner scope is a 404, as on the users routes. */
    private UserView requireVisible(Jwt jwt, UUID userId) {
        CreditsController.requireEnabled(creditAccounts);
        return userService.getUser(UUID.fromString(jwt.getSubject()), userId);
    }

    /** An account that has not confirmed its email holds no credit, as with the signup grant. */
    private static void requireConfirmed(UserView member) {
        if (member.emailConfirmedAt() == null) {
            throw new UnprocessableEntityException(new LocalizedMessage("credits.adjustment.unconfirmed"),
                    "CREDIT_ADJUSTMENT_UNCONFIRMED");
        }
    }

    /** {@code adjustmentLimit}: the most credit one adjustment may add or remove. */
    record MemberCredits(
            @Schema(requiredMode = RequiredMode.REQUIRED) long balance,
            @Schema(requiredMode = RequiredMode.REQUIRED) long granted,
            @Schema(requiredMode = RequiredMode.REQUIRED) long adjustmentLimit) {
    }

    /** {@code actorEmail} is null for anything but an adjustment, and when the admin's account is gone. */
    record MemberCreditLedgerItem(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) LedgerEntryType type,
            @Schema(requiredMode = RequiredMode.REQUIRED) long amount,
            @Schema(nullable = true) UUID runId,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt,
            @Schema(nullable = true) String reason,
            @Schema(nullable = true) String actorEmail) {
    }

    record MemberCreditLedgerPage(
            @Schema(requiredMode = RequiredMode.REQUIRED) List<MemberCreditLedgerItem> items,
            @Schema(nullable = true) String nextCursor) {
    }

    /**
     * {@code amount} is negative to remove credit. {@code idempotencyKey} is one per intended adjustment, kept
     * across retries. {@code stepUpProof} is minted at {@code POST /api/v1/me/step-up} for {@code CREDIT_ADJUSTMENT}.
     */
    record CreditAdjustmentRequest(
            @NotNull Long amount,
            @NotBlank @Size(max = MAX_REASON) String reason,
            @NotNull UUID idempotencyKey,
            String stepUpProof) {
    }

    record CreditAdjustmentResult(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) long amount,
            @Schema(requiredMode = RequiredMode.REQUIRED) long balance,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt) {
    }
}
