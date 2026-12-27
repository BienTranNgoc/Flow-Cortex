package com.flowcortex.user.web;

import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.accountdeletion.AccountDeletionGate;
import com.flowcortex.user.accountdeletion.AccountDeletionView;
import com.flowcortex.user.api.AccessTokenResponse;
import com.flowcortex.user.api.AuthService;
import com.flowcortex.user.api.AuthSession;
import com.flowcortex.user.api.ConfirmedEmailSession;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.OwnProfiles;
import com.flowcortex.user.api.SessionOutcome;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.user.application.JwtClaims;
import com.flowcortex.user.application.RoleCatalog;
import com.flowcortex.user.authz.CallerFacts;
import com.flowcortex.user.authz.CallerFactsLoader;
import com.flowcortex.user.phone.PhoneGate;
import com.flowcortex.user.totp.TotpService;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/auth}: password login, rate-limited self-registration with its email
 * confirmation ({@code confirm-email}, {@code resend-confirmation}), password reset by emailed
 * link ({@code forgot-password}, {@code reset-password}), Google OAuth callback
 * (authorize lives in {@link OAuthController}), refresh, logout, the caller's own profile
 * ({@code me}), and self-service names update
 * ({@code profile}: display, first and last name). Email/role/status are admin-mediated only.
 *
 * <p>Responses carry the access token only; the refresh token lives in an HttpOnly cookie that
 * refresh and logout read back (never a request body).
 */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private final AuthService authService;
    private final UserDirectory userDirectory;
    private final OwnProfiles ownProfiles;
    private final RefreshCookieSupport cookieSupport;
    private final CallerFactsLoader callerFacts;
    private final PhoneGate phoneGate;
    private final AccountDeletionGate accountDeletionGate;
    private final RoleCatalog roleCatalog;
    private final TotpService totp;

    AuthController(AuthService authService, UserDirectory userDirectory, OwnProfiles ownProfiles,
            RefreshCookieSupport cookieSupport, CallerFactsLoader callerFacts, PhoneGate phoneGate,
            AccountDeletionGate accountDeletionGate, RoleCatalog roleCatalog, TotpService totp) {
        this.roleCatalog = roleCatalog;
        this.totp = totp;
        this.authService = authService;
        this.userDirectory = userDirectory;
        this.ownProfiles = ownProfiles;
        this.cookieSupport = cookieSupport;
        this.callerFacts = callerFacts;
        this.phoneGate = phoneGate;
        this.accountDeletionGate = accountDeletionGate;
    }

    /**
     * 200 with the session, or 202 {@code totp_required} with a challenge cookie and no token when the
     * account has TOTP on; {@code POST /login/totp} then completes the sign-in.
     */
    @SecurityRequirements
    @ApiResponse(responseCode = "200", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = AccessTokenResponse.class)))
    @ApiResponse(responseCode = "202", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = TotpChallengeResponse.class)))
    @PostMapping(value = "/login", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> login(@Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
        SessionOutcome outcome = authService.login(request.email(), request.password(),
                Boolean.TRUE.equals(request.rememberMe()),
                servletRequest.getRemoteAddr(), servletRequest.getHeader(HttpHeaders.USER_AGENT));
        if (outcome instanceof SessionOutcome.Challenged challenged) {
            cookieSupport.attachChallengeCookie(servletRequest, servletResponse, challenged);
            return ResponseEntity.accepted().body(TotpChallengeResponse.of(challenged));
        }
        AuthSession session = ((SessionOutcome.Opened) outcome).session();
        cookieSupport.attachRefreshCookie(servletRequest, servletResponse, session);
        return ResponseEntity.ok(session.toResponse());
    }

    /** 202 without a session while email confirmation is on; 201 with the first session when it is off. */
    @SecurityRequirements
    @ApiResponse(responseCode = "201", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = AccessTokenResponse.class)))
    @ApiResponse(responseCode = "202", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ConfirmationSentResponse.class)))
    @PostMapping(value = "/register", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> register(@Valid @RequestBody RegisterRequest request,
            HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
        Optional<AuthSession> session = authService.register(request.email(), request.password(),
                request.firstName(), request.lastName(), request.username(),
                Boolean.TRUE.equals(request.rememberMe()), servletRequest.getRemoteAddr(),
                servletRequest.getHeader(HttpHeaders.USER_AGENT));
        if (session.isEmpty()) {
            return ResponseEntity.accepted().body(ConfirmationSentResponse.SENT);
        }
        cookieSupport.attachRefreshCookie(servletRequest, servletResponse, session.get());
        return ResponseEntity.status(HttpStatus.CREATED).body(session.get().toResponse());
    }

    @SecurityRequirements
    @ApiResponse(responseCode = "200", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ConfirmEmailResponse.class)))
    @ApiResponse(responseCode = "202", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = TotpLinkChallengeResponse.class)))
    @ApiResponse(responseCode = "422", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/confirm-email", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> confirmEmail(@Valid @RequestBody ConfirmEmailRequest request,
            HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
        ConfirmedEmailSession confirmed = authService.confirmEmail(request.token(), servletRequest.getRemoteAddr(),
                servletRequest.getHeader(HttpHeaders.USER_AGENT));
        return signedInFromLink(confirmed, servletRequest, servletResponse);
    }

    /**
     * Opens an emailed set-password link: signs its account in and hands out the password-setup token; 202 with
     * a challenge cookie instead of a session when the account has TOTP on.
     */
    @SecurityRequirements
    @ApiResponse(responseCode = "200", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ConfirmEmailResponse.class)))
    @ApiResponse(responseCode = "202", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = TotpLinkChallengeResponse.class)))
    @ApiResponse(responseCode = "422", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/password-link", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> openPasswordLink(@Valid @RequestBody ConfirmEmailRequest request,
            HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
        ConfirmedEmailSession opened = authService.openPasswordLink(request.token(), servletRequest.getRemoteAddr(),
                servletRequest.getHeader(HttpHeaders.USER_AGENT));
        return signedInFromLink(opened, servletRequest, servletResponse);
    }

    private ResponseEntity<?> signedInFromLink(ConfirmedEmailSession opened, HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        if (opened.outcome() instanceof SessionOutcome.Challenged challenged) {
            cookieSupport.attachChallengeCookie(servletRequest, servletResponse, challenged);
            return ResponseEntity.accepted().body(new TotpLinkChallengeResponse(TotpChallengeResponse.REQUIRED,
                    challenged.ttl().toSeconds(), opened.passwordSetupRequired(), opened.passwordSetupToken()));
        }
        AuthSession session = ((SessionOutcome.Opened) opened.outcome()).session();
        cookieSupport.attachRefreshCookie(servletRequest, servletResponse, session);
        return ResponseEntity.ok(new ConfirmEmailResponse(session.accessToken(), session.expiresIn(),
                opened.passwordSetupRequired(), opened.passwordSetupToken()));
    }

    /**
     * Always 202, whether or not the email belongs to an account that needs a confirmation or
     * set-password link.
     */
    @SecurityRequirements
    @ApiResponse(responseCode = "202")
    @PostMapping(value = "/resend-confirmation", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ConfirmationSentResponse> resendConfirmation(@Valid @RequestBody ResendConfirmationRequest request,
            HttpServletRequest servletRequest) {
        authService.resendConfirmation(request.email(), servletRequest.getRemoteAddr(),
                servletRequest.getHeader(HttpHeaders.USER_AGENT));
        return ResponseEntity.accepted().body(ConfirmationSentResponse.SENT);
    }

    /** Always 202 for a valid email, whatever account it belongs to; 503 while password reset is off. */
    @SecurityRequirements
    @ApiResponse(responseCode = "202")
    @ApiResponse(responseCode = "429", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/forgot-password", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ResetRequestedResponse> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request,
            HttpServletRequest servletRequest) {
        authService.requestPasswordReset(request.email(), servletRequest.getRemoteAddr(),
                servletRequest.getHeader(HttpHeaders.USER_AGENT));
        return ResponseEntity.accepted().body(ResetRequestedResponse.REQUESTED);
    }

    /** Sets the new password from an emailed reset link; opens no session. 503 while password reset is off. */
    @SecurityRequirements
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "422", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/reset-password", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PasswordResetResponse> resetPassword(@Valid @RequestBody ResetPasswordRequest request,
            HttpServletRequest servletRequest) {
        String email = authService.resetPassword(request.token(), request.password(), servletRequest.getRemoteAddr(),
                servletRequest.getHeader(HttpHeaders.USER_AGENT));
        return ResponseEntity.ok(new PasswordResetResponse(PasswordResetResponse.RESET, email));
    }

    @SecurityRequirements
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "401", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/refresh", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AccessTokenResponse> refresh(HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        Optional<AuthSession> session = Optional.ofNullable(cookieSupport.readRefreshCookie(servletRequest))
                .flatMap(raw -> authService.refresh(raw, servletRequest.getRemoteAddr(),
                        servletRequest.getHeader(HttpHeaders.USER_AGENT)));
        if (session.isEmpty()) {
            cookieSupport.clearRefreshCookie(servletRequest, servletResponse);
            throw new BadCredentialsException("Refresh token is not valid");
        }
        cookieSupport.attachRefreshCookie(servletRequest, servletResponse, session.get());
        return ResponseEntity.ok(session.get().toResponse());
    }

    @SecurityRequirements
    @ApiResponse(responseCode = "204")
    @PostMapping("/logout")
    ResponseEntity<Void> logout(HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
        authService.logout(Optional.ofNullable(cookieSupport.readRefreshCookie(servletRequest)),
                servletRequest.getRemoteAddr(), servletRequest.getHeader(HttpHeaders.USER_AGENT));
        cookieSupport.clearRefreshCookie(servletRequest, servletResponse);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<MeResponse> me(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(meOf(subjectId(jwt), JwtClaims.mfaOf(jwt)));
    }

    @PutMapping(value = "/profile", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<MeResponse> updateProfile(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ProfileUpdateRequest request) {
        UUID id = subjectId(jwt);
        ownProfiles.updateNames(id, request.name(), request.firstName(), request.lastName());
        return ResponseEntity.ok(meOf(id, JwtClaims.mfaOf(jwt)));
    }

    /**
     * One by-code role lookup per call: the role name is not part of the per-request {@link CurrentUser}.
     * {@code sessionMfa}: the caller's access token carries the second-factor claim.
     */
    private MeResponse meOf(UUID id, boolean sessionMfa) {
        CurrentUser user = userDirectory.findById(id)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("user.notFound", id)));
        String roleName = roleCatalog.names().getOrDefault(user.role(), user.role());
        TotpState totpState = new TotpState(totp.isEnabled(id), totp.isRequired(user.role()), sessionMfa);
        return MeResponse.from(user, roleName, callerFacts.load(id, sessionMfa), phoneGate.holds(id),
                accountDeletionGate.view(id), totpState);
    }

    private static UUID subjectId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }

    record LoginRequest(@NotBlank @jakarta.validation.constraints.Size(max = 254) String email,
            @NotBlank String password, Boolean rememberMe) {
    }

    /** {@code @NotBlank} refuses whitespace-only names; the service stores them trimmed. */
    record RegisterRequest(
            @NotBlank(message = "First name is required") @Size(max = 100) String firstName,
            @NotBlank(message = "Last name is required") @Size(max = 100) String lastName,
            @Pattern(regexp = "^[a-z0-9_]{3,20}$", message = "Use 3–20 lowercase letters, digits or _") String username,
            @NotBlank @jakarta.validation.constraints.Email @Size(max = 254) String email,
            @Schema(description = StrongPassword.OPENAPI_DESCRIPTION)
            @NotBlank @Size(min = 8, max = 72) @MaxUtf8Bytes(72) @StrongPassword String password,
            Boolean rememberMe) {
    }

    record ConfirmEmailRequest(@NotBlank @Size(max = 128) String token) {
    }

    /**
     * {@code passwordSetupRequired}: the account has no password yet; the app asks for one next and
     * sends {@code passwordSetupToken} with it ({@code null} when no password is needed).
     */
    record ConfirmEmailResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accessToken,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long expiresIn,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean passwordSetupRequired,
            String passwordSetupToken) {
    }

    record ResendConfirmationRequest(@NotBlank @jakarta.validation.constraints.Email @Size(max = 254) String email) {
    }

    record ConfirmationSentResponse(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status) {
        static final ConfirmationSentResponse SENT = new ConfirmationSentResponse("confirmation_sent");
    }

    /** The address is trimmed before it is validated, so a pasted " an@example.com " is accepted. */
    record ForgotPasswordRequest(@NotBlank @jakarta.validation.constraints.Email @Size(max = 254) String email) {
        ForgotPasswordRequest {
            email = email == null ? null : email.strip();
        }
    }

    record ResetRequestedResponse(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status) {
        static final ResetRequestedResponse REQUESTED = new ResetRequestedResponse("reset_requested");
    }

    record ResetPasswordRequest(
            @NotBlank @Size(max = 128) String token,
            @Schema(description = StrongPassword.OPENAPI_DESCRIPTION)
            @NotBlank @Size(min = 8, max = 72) @MaxUtf8Bytes(72) @StrongPassword String password) {
    }

    record PasswordResetResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String email) {
        static final String RESET = "password_reset";
    }

    /** The service stores the names trimmed; a blank first or last name clears it. */
    record ProfileUpdateRequest(@NotBlank @Size(max = 255) String name, @Size(max = 100) String firstName,
            @Size(max = 100) String lastName) {
    }

    /**
     * {@code passwordSetupRequired}: the account has no password and no Google sign-in, so once this
     * session ends nothing gets it back in; the app sends the member to set a password first.
     * {@code permissions}: the caller's effective admin keys sorted by key (empty for an end user and
     * once deactivated); {@code adminDisabled}: the admin console access is deactivated;
     * {@code phoneVerificationRequired}: the phone gate holds this caller until a number is verified;
     * {@code accountDeletion}: the account's deletion request while it is pending or past its deadline,
     * {@code null} otherwise.
     * {@code role} is the role code; {@code roleName} its current display name (the code when no role row is found).
     * {@code totp}: the second-factor state of the account and of this session.
     */
    record MeResponse(UUID id, String email, String name, String role,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String roleName, String status,
            boolean hasPassword, boolean passwordSetupRequired,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Permission> permissions,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean adminDisabled,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean phoneVerificationRequired,
            AccountDeletionView accountDeletion,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) TotpState totp) {
        static MeResponse from(CurrentUser user, String roleName, CallerFacts facts,
                boolean phoneVerificationRequired, Optional<AccountDeletionView> accountDeletion,
                TotpState totp) {
            List<Permission> keys = facts.effectiveKeys().stream()
                    .sorted(Comparator.comparing(Permission::key)).toList();
            return new MeResponse(user.id(), user.email(), user.name(), user.role(), roleName, user.status(),
                    user.hasPassword(), user.passwordSetupRequired(), keys, facts.adminDisabled(),
                    phoneVerificationRequired, accountDeletion.orElse(null), totp);
        }
    }

    /**
     * {@code enabled}: the account has TOTP on; {@code required}: it is a console account and the requirement
     * is on; {@code verified}: this session passed a TOTP or recovery code.
     */
    record TotpState(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean required,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean verified) {
    }

    /** The 202 of a sign-in that owes a code; the challenge itself travels in an HttpOnly cookie. */
    record TotpChallengeResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long expiresIn) {
        static final String REQUIRED = "totp_required";

        static TotpChallengeResponse of(SessionOutcome.Challenged challenged) {
            return new TotpChallengeResponse(REQUIRED, challenged.ttl().toSeconds());
        }
    }

    /** The 202 of an emailed link whose account owes a code: the challenge plus what the link carried. */
    record TotpLinkChallengeResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long expiresIn,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean passwordSetupRequired,
            String passwordSetupToken) {
    }
}
