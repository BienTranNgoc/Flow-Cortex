package com.flowcortex.settings.web;

import com.flowcortex.settings.infrastructure.AuthLookStore.Period;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code state} is judged at the response's instant; {@code updatedBy} is an email, null when that account is gone. */
@Schema(name = "AuthLookPeriod")
record AuthLookPeriodResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"christmas", "tet"}) String look,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant startsAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant endsAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) State state,
        @Schema(requiredMode = RequiredMode.REQUIRED) int version,
        @Schema(requiredMode = RequiredMode.REQUIRED, types = {"string", "null"}) String updatedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant updatedAt) {

    enum State {
        LIVE, UPCOMING, ENDED
    }

    static AuthLookPeriodResponse of(Period period, Instant now, Map<UUID, String> emails) {
        State state = !period.endsAt().isAfter(now) ? State.ENDED
                : period.startsAt().isAfter(now) ? State.UPCOMING : State.LIVE;
        return new AuthLookPeriodResponse(period.id(), period.look(), period.startsAt(), period.endsAt(), state,
                period.version(), period.updatedBy() == null ? null : emails.get(period.updatedBy()),
                period.updatedAt());
    }
}
