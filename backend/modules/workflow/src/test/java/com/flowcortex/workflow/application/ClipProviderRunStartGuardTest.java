package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.api.ClipAvailability;
import com.flowcortex.workflow.api.ClipDailyLimitException;
import com.flowcortex.workflow.api.ClipRegionBlockedException;
import com.flowcortex.workflow.api.FilmWorkflow;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class ClipProviderRunStartGuardTest {

    private static final Instant NOW = Instant.parse("2026-12-18T14:00:00Z");
    private static final Instant DAY_START = Instant.parse("2026-12-17T17:00:00Z");
    private static final Instant REOPENS_AT = Instant.parse("2026-12-18T17:00:00Z");
    private static final StartContext CONTEXT = new StartContext(false);
    private static final List<StepDef> CLIP = List.of(new StepDef(1, "script", "llm.text", null, null),
            new StepDef(2, "clip", "generate_video", null, null));
    private static final List<StepDef> TEXT_ONLY = List.of(new StepDef(1, "script", "llm.text", null, null));

    private final GeoCountryLookup geo = mock(GeoCountryLookup.class);
    private final ClipRunClaims claims = mock(ClipRunClaims.class);
    private final ClipCallTargets callTargets = mock(ClipCallTargets.class);
    private final UUID owner = UUID.randomUUID();

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private ClipProviderRunStartGuard guard(String provider, int dailyRuns) {
        return guardAt(NOW, provider, dailyRuns);
    }

    private ClipProviderRunStartGuard guardAt(Instant now, String provider, int dailyRuns) {
        return new ClipProviderRunStartGuard(new ClipGuardProperties(provider, "", dailyRuns, ""), geo, claims,
                Clock.fixed(now, ZoneOffset.UTC), callTargets);
    }

    private void requestFrom(String ip, String country) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(ip);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(geo.countryOf(ip)).thenReturn(country == null ? Optional.empty() : Optional.of(country));
    }

    @Test
    void anotherProviderIsInertForRegionAndLimit() {
        requestFrom("203.0.113.9", "KR");
        when(claims.claimIfBelow(any(), anyInt(), any(), any())).thenReturn(false);

        assertThatCode(() -> guard("fixture", 5).check(owner, UUID.randomUUID(), CLIP, CONTEXT))
                .doesNotThrowAnyException();
        verify(claims, never()).claimIfBelow(any(), anyInt(), any(), any());
    }

    @Test
    void aStartWithoutAClipStepIsNeitherRefusedNorClaimed() {
        requestFrom("203.0.113.9", "KR");

        assertThatCode(() -> guard(" H3 ", 5).check(owner, UUID.randomUUID(), TEXT_ONLY, CONTEXT))
                .doesNotThrowAnyException();
        verify(claims, never()).claimIfBelow(any(), anyInt(), any(), any());
    }

    @Test
    void aFilmRunIsNeitherCountedNorRefusedByTheDailyLimit() {
        requestFrom("192.0.2.1", "VN");

        assertThatCode(() -> guard("h3", 5).check(owner, FilmWorkflow.ID, CLIP, CONTEXT)).doesNotThrowAnyException();

        verify(claims, never()).claimIfBelow(any(), anyInt(), any(), any());
        verify(claims, never()).count(any(), any(), any());
    }

    @Test
    void aFilmRunAndAFilmPressAreRefusedFromABlockedCountry() {
        requestFrom("203.0.113.9", "KR");

        assertThatThrownBy(() -> guard("h3", 5).check(owner, FilmWorkflow.ID, CLIP, CONTEXT))
                .isInstanceOf(ClipRegionBlockedException.class);
        assertThatThrownBy(() -> guard("h3", 5).requireRegionForClips())
                .isInstanceOf(ClipRegionBlockedException.class);
        assertThatCode(() -> guard("seedance", 5).requireRegionForClips()).doesNotThrowAnyException();
    }

    @Test
    void aBlockedCountryIsRefusedWithoutAClaim() {
        requestFrom("203.0.113.9", "KR");

        assertThatThrownBy(() -> guard(" H3 ", 5).check(owner, UUID.randomUUID(), CLIP, CONTEXT))
                .isInstanceOf(ClipRegionBlockedException.class);
        verify(claims, never()).claimIfBelow(any(), anyInt(), any(), any());
    }

    @Test
    void aCountryOutsideTheListPasses() {
        requestFrom("192.0.2.1", "VN");
        when(claims.claimIfBelow(owner, 5, DAY_START, NOW)).thenReturn(true);

        assertThatCode(() -> guard("h3", 5).check(owner, UUID.randomUUID(), CLIP, CONTEXT))
                .doesNotThrowAnyException();
    }

    @Test
    void anUnknownCountryAndNoRequestAreAllowed() {
        requestFrom("127.0.0.1", null);
        when(claims.claimIfBelow(owner, 5, DAY_START, NOW)).thenReturn(true);
        assertThatCode(() -> guard("h3", 5).check(owner, UUID.randomUUID(), CLIP, CONTEXT)).doesNotThrowAnyException();

        RequestContextHolder.resetRequestAttributes();
        assertThatCode(() -> guard("h3", 5).check(owner, UUID.randomUUID(), CLIP, CONTEXT)).doesNotThrowAnyException();
    }

    @Test
    void theFifthRunClaimsAPlaceAndTheSixthIsRefusedWithTheNextVietnameseMidnight() {
        requestFrom("192.0.2.1", "VN");
        when(claims.claimIfBelow(owner, 5, DAY_START, NOW)).thenReturn(true, false);
        ClipProviderRunStartGuard guard = guard("h3", 5);

        guard.check(owner, UUID.randomUUID(), CLIP, CONTEXT);
        verify(claims).claimIfBelow(owner, 5, DAY_START, NOW);

        assertThatThrownBy(() -> guard.check(owner, UUID.randomUUID(), CLIP, CONTEXT))
                .isInstanceOfSatisfying(ClipDailyLimitException.class, e -> {
                    assertThat(e.limit()).isEqualTo(5);
                    assertThat(e.reopensAt()).isEqualTo(REOPENS_AT);
                });
    }

    @Test
    void justAfterVietnameseMidnightTheNewDayStartsFromItsOwnBoundary() {
        Instant justAfter = Instant.parse("2026-12-18T17:00:01Z");
        Instant newDayStart = Instant.parse("2026-12-18T17:00:00Z");
        requestFrom("192.0.2.1", "VN");
        when(claims.claimIfBelow(owner, 5, newDayStart, justAfter)).thenReturn(true);

        assertThatCode(() -> guardAt(justAfter, "h3", 5).check(owner, UUID.randomUUID(), CLIP, CONTEXT))
                .doesNotThrowAnyException();
        verify(claims).claimIfBelow(owner, 5, newDayStart, justAfter);
    }

    @Test
    void aLimitOfZeroTurnsTheLimitOffButKeepsTheRegionBlock() {
        requestFrom("192.0.2.1", "VN");
        assertThatCode(() -> guard("h3", 0).check(owner, UUID.randomUUID(), CLIP, CONTEXT)).doesNotThrowAnyException();
        verify(claims, never()).claimIfBelow(any(), anyInt(), any(), any());

        requestFrom("203.0.113.9", "KR");
        assertThatThrownBy(() -> guard("h3", 0).check(owner, UUID.randomUUID(), CLIP, CONTEXT))
                .isInstanceOf(ClipRegionBlockedException.class);
    }

    @Test
    void checkOnlyModeCountsWithoutClaiming() {
        requestFrom("192.0.2.1", "VN");
        when(claims.count(owner, DAY_START, NOW)).thenReturn(4, 5);
        ClipProviderRunStartGuard guard = guard("h3", 5);

        ClipClaimMode.CHECK_ONLY.around(() -> guard.check(owner, UUID.randomUUID(), CLIP, CONTEXT));
        assertThatThrownBy(() -> ClipClaimMode.CHECK_ONLY.around(
                () -> guard.check(owner, UUID.randomUUID(), CLIP, CONTEXT)))
                .isInstanceOf(ClipDailyLimitException.class);
        verify(claims, never()).claimIfBelow(any(), anyInt(), any(), any());
    }

    @Test
    void checkRegionRefusesABlockedCountryOnlyForClipSteps() {
        requestFrom("198.51.100.1", "DE");

        assertThatThrownBy(() -> guard("h3", 5).checkRegion(owner, CLIP))
                .isInstanceOf(ClipRegionBlockedException.class);
        assertThatCode(() -> guard("h3", 5).checkRegion(owner, TEXT_ONLY)).doesNotThrowAnyException();
        assertThatCode(() -> guard("fixture", 5).checkRegion(owner, CLIP)).doesNotThrowAnyException();
        verify(claims, never()).claimIfBelow(any(), anyInt(), any(), any());
    }

    @Test
    void aStartThatCallsAClipWorkflowIsRefusedFromABlockedCountryWithoutAClaim() {
        requestFrom("203.0.113.9", "KR");
        UUID callee = UUID.randomUUID();
        when(callTargets.stepsOf(owner, callee)).thenReturn(CLIP);

        assertThatThrownBy(() -> guard("h3", 5).check(owner, UUID.randomUUID(), callsTo(callee), CONTEXT))
                .isInstanceOf(ClipRegionBlockedException.class);
        verify(claims, never()).claimIfBelow(any(), anyInt(), any(), any());
    }

    @Test
    void savingAScheduleThatCallsAClipWorkflowIsRefusedFromABlockedCountry() {
        requestFrom("198.51.100.1", "GB");
        UUID callee = UUID.randomUUID();
        when(callTargets.stepsOf(owner, callee)).thenReturn(CLIP);

        assertThatThrownBy(() -> guard("h3", 5).checkRegion(owner, callsTo(callee)))
                .isInstanceOf(ClipRegionBlockedException.class);
    }

    @Test
    void aCallToATextOnlyWorkflowIsNotGuardedAndTakesNoPlace() {
        requestFrom("203.0.113.9", "KR");
        UUID callee = UUID.randomUUID();
        when(callTargets.stepsOf(owner, callee)).thenReturn(TEXT_ONLY);

        assertThatCode(() -> guard("h3", 5).check(owner, UUID.randomUUID(), callsTo(callee), CONTEXT))
                .doesNotThrowAnyException();
        verify(claims, never()).claimIfBelow(any(), anyInt(), any(), any());
    }

    private static List<StepDef> callsTo(UUID callee) {
        return List.of(new StepDef(1, "script", "llm.text", null, null),
                new StepDef(2, "call", "workflow.call", "{\"workflowId\":\"" + callee + "\"}", null));
    }

    @Test
    void availabilityIsOpenWhenInactive() {
        requestFrom("203.0.113.9", "KR");
        assertThat(guard("fixture", 5).forOwner(owner)).isEqualTo(ClipAvailability.open());
    }

    @Test
    void availabilityReportsRegionBeforeTheDailyLimit() {
        requestFrom("203.0.113.9", "KR");
        when(claims.count(eq(owner), any(), any())).thenReturn(5);

        assertThat(guard("h3", 5).forOwner(owner)).isEqualTo(ClipAvailability.regionBlocked().withColdStartNotice(true));
    }

    @Test
    void availabilityReportsTheDailyLimitWithTheReopeningInstant() {
        requestFrom("192.0.2.1", "VN");
        when(claims.count(owner, DAY_START, NOW)).thenReturn(5);

        assertThat(guard("h3", 5).forOwner(owner))
                .isEqualTo(ClipAvailability.dailyLimit(5, REOPENS_AT).withColdStartNotice(true));
    }

    @Test
    void anAnonymousCallerIsJudgedByRegionAloneAndNeverCounted() {
        requestFrom("192.0.2.1", "VN");

        assertThat(guard("h3", 5).forOwner(null)).isEqualTo(ClipAvailability.open().withColdStartNotice(true));
        verify(claims, never()).count(any(), any(), any());
    }

    @Test
    void availabilityIsOpenBelowTheLimit() {
        requestFrom("192.0.2.1", "VN");
        when(claims.count(owner, DAY_START, NOW)).thenReturn(4);

        assertThat(guard("h3", 5).forOwner(owner)).isEqualTo(ClipAvailability.open().withColdStartNotice(true));
        verify(claims, never()).claimIfBelow(any(), anyInt(), any(), any());
    }

    @Test
    void theColdStartNoticeIsOnForH3AndOffForAnyOtherProvider() {
        requestFrom("192.0.2.1", "VN");

        assertThat(guard("h3", 5).forOwner(owner).coldStartNotice()).isTrue();
        assertThat(guard(" H3 ", 0).forOwner(owner).coldStartNotice()).isTrue();
        assertThat(guard("fixture", 5).forOwner(owner).coldStartNotice()).isFalse();
        assertThat(guard("seedance", 5).forOwner(owner).coldStartNotice()).isFalse();
    }
}
