package com.flowcortex.app.features;

import com.flowcortex.app.features.FeatureSwitchCatalog.Reading;
import com.flowcortex.billing.api.SimulatedPayments;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import java.security.Principal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The feature switches the member app adapts to. {@code passwordReset}, {@code runCancellation},
 * {@code supportWidget} and {@code supportAssistant} are runtime switches read on every request; the
 * rest are server configuration read at startup (a change needs a restart). Public, since the sign-in
 * and registration pages need them before there is a session. {@code simulatedTopups} depends on the
 * caller: on only when the server switch is and this caller may pay. Lives in {@code :boot:app} because
 * the switches belong to several modules.
 */
@RestController
@RequestMapping("/api/v1")
public class FeaturesController {

    private final FeatureSwitchCatalog catalog;
    private final SimulatedPayments payments;

    FeaturesController(FeatureSwitchCatalog catalog, SimulatedPayments payments) {
        this.catalog = catalog;
        this.payments = payments;
    }

    @SecurityRequirements
    @GetMapping(value = "/features", produces = MediaType.APPLICATION_JSON_VALUE)
    public FeaturesResponse features(Principal caller) {
        return response(catalog.read(), caller == null ? null : UUID.fromString(caller.getName()));
    }

    private FeaturesResponse response(List<Reading> readings, UUID member) {
        Map<String, Boolean> byName = new HashMap<>();
        readings.forEach(reading -> byName.put(reading.name(), reading.value()));
        return new FeaturesResponse(byName.get("emailConfirmation"), byName.get("phoneVerification"),
                byName.get("uploadContentCheck"), byName.get("runCancellation"), byName.get("credits"),
                byName.get("passwordReset"), byName.get("supportWidget"), byName.get("supportAssistant"),
                byName.get("personalAccessTokens"), byName.get("onboarding"), byName.get("chat"), byName.get("drive"),
                byName.get("schedules"), byName.get("community"), byName.get("checkout"), byName.get("testPayments"),
                byName.get("trash"), byName.get("telegramDelivery"), byName.get("emailDelivery"),
                byName.get("slackDelivery"), byName.get("simulatedTopups") && payments.openTo(member));
    }

    public record FeaturesResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean emailConfirmation,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean phoneVerification,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean uploadContentCheck,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean runCancellation,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean credits,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean passwordReset,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean supportWidget,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean supportAssistant,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean personalAccessTokens,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean onboarding,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean chat,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean drive,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean schedules,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean community,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean checkout,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean testPayments,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean trash,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean telegramDelivery,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean emailDelivery,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean slackDelivery,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean simulatedTopups) {
    }
}
