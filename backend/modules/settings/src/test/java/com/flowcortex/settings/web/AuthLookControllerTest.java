package com.flowcortex.settings.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingActors;
import com.flowcortex.settings.application.AuthLookConflictException;
import com.flowcortex.settings.application.AuthLookService;
import com.flowcortex.settings.application.AuthLookService.HistoryEntry;
import com.flowcortex.settings.application.AuthLookService.Schedule;
import com.flowcortex.settings.application.AuthLookService.Values;
import com.flowcortex.settings.infrastructure.AuthLookStore.Period;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.PageView;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.LocaleResolver;

class AuthLookControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");

    private final AuthLookService looks = mock(AuthLookService.class);
    private final SettingActors actors = mock(SettingActors.class);
    private final AdminAuthLookController admin = new AdminAuthLookController(looks, actors);
    private final UUID actor = UUID.randomUUID();

    private final Period live = period("christmas", NOW.minusSeconds(60), NOW.plusSeconds(60), actor);
    private final Period coming = period("tet", NOW.plusSeconds(60), NOW.plusSeconds(120), null);
    private final Period ended = period("tet", NOW.minusSeconds(120), NOW.minusSeconds(60), actor);

    private static Period period(String look, Instant start, Instant end, UUID by) {
        return new Period(UUID.randomUUID(), look, start, end, 1, by, start);
    }

    @Test
    void thePublicReadSaysOnlyTheLiveLookAndItsEndAndIsNotCached() {
        AuthLookController controller = new AuthLookController(looks);
        when(looks.live()).thenReturn(Optional.of(live), Optional.empty());

        var season = controller.get();
        var none = controller.get();

        assertThat(season.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(season.getBody()).isEqualTo(new AuthLookController.AuthLookResponse("christmas", live.endsAt()));
        assertThat(none.getBody()).isEqualTo(new AuthLookController.AuthLookResponse("default", null));
    }

    @Test
    void everyWriteAnswersTheScheduleWithStatesAndEmails() {
        when(looks.schedule()).thenReturn(new Schedule(NOW, List.of(live, coming, ended)));
        when(looks.loginUrl()).thenReturn("https://app.example.com/login");
        when(actors.emailsOf(Set.of(actor))).thenReturn(Map.of(actor, "admin@example.com"));
        Principal caller = actor::toString;

        var body = admin.create(caller,
                new AdminAuthLookController.AuthLookPeriodCreate("tet", null, coming.endsAt(), null));
        admin.update(caller, live.id(), new AdminAuthLookController.AuthLookPeriodUpdate(coming.endsAt(), 1));
        admin.end(caller, live.id(), new AdminAuthLookController.AuthLookPeriodEnd(1));
        admin.delete(caller, coming.id(), 1);

        verify(looks).create("tet", null, coming.endsAt(), false, actor);
        verify(looks).updateEnd(live.id(), coming.endsAt(), 1, actor);
        verify(looks).end(live.id(), 1, actor);
        verify(looks).delete(coming.id(), 1, actor);
        assertThat(body.periods()).extracting(period -> period.state().name())
                .containsExactly("LIVE", "UPCOMING", "ENDED");
        assertThat(body.live().id()).isEqualTo(live.id());
        assertThat(body.live().updatedBy()).isEqualTo("admin@example.com");
        assertThat(body.next().id()).isEqualTo(coming.id());
        assertThat(body.next().updatedBy()).isNull();
        assertThat(body.serverTime()).isEqualTo(NOW);
        assertThat(body.loginUrl()).isEqualTo("https://app.example.com/login");
    }

    @Test
    void anEmptyScheduleHasNoLiveOrNextAndAsksForNoEmail() {
        when(looks.schedule()).thenReturn(new Schedule(NOW, List.of()));

        var body = admin.get();

        assertThat(body.live()).isNull();
        assertThat(body.next()).isNull();
        assertThat(body.periods()).isEmpty();
    }

    @Test
    void historyNamesTheAccountAndReadsAGoneOneAsNull() {
        Values values = new Values("tet", NOW, NOW.plusSeconds(1));
        when(looks.history(0, 20)).thenReturn(new PageView<>(List.of(new HistoryEntry(null, values, actor, NOW),
                new HistoryEntry(values, null, null, NOW)), 0, 20, 2));
        when(actors.emailsOf(Set.of(actor))).thenReturn(Map.of(actor, "admin@example.com"));

        var history = admin.history(0, 20);

        assertThat(history.items()).extracting(AdminAuthLookController.AuthLookHistoryEntry::changedBy)
                .containsExactly("admin@example.com", null);
        assertThat(history.items().get(0).newValue()).isEqualTo(values);
    }

    @Test
    void aConflictCarriesItsCodeAndThePeriodInTheWay() {
        MessageSource messages = mock(MessageSource.class);
        LocaleResolver locales = mock(LocaleResolver.class);
        when(locales.resolveLocale(any())).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(any(), any(Locale.class))).thenReturn("refused");
        when(actors.emailsOf(List.of(actor))).thenReturn(Map.of(actor, "admin@example.com"));
        StaticListableBeanFactory beans = new StaticListableBeanFactory(Map.of("actors", actors));
        AuthLookProblemHandler handler =
                new AuthLookProblemHandler(beans.getBeanProvider(SettingActors.class), messages, locales);
        HttpServletRequest request = mock(HttpServletRequest.class);

        var stale = handler.conflict(new AuthLookConflictException("auth_look_stale",
                new LocalizedMessage("authLook.stale"), live, NOW), request);
        var unowned = handler.conflict(new AuthLookConflictException("auth_look_overlap",
                new LocalizedMessage("authLook.overlap"), coming, NOW), request);
        var unseen = handler.conflict(new AuthLookConflictException("auth_look_overlap",
                new LocalizedMessage("authLook.overlap"), null, NOW), request);

        assertThat(stale.getStatus()).isEqualTo(409);
        assertThat(stale.getProperties()).containsEntry("code", "auth_look_stale")
                .containsEntry("period", AuthLookPeriodResponse.of(live, NOW, Map.of(actor, "admin@example.com")));
        assertThat(unowned.getProperties()).containsKey("period");
        assertThat(unseen.getProperties()).containsOnlyKeys("code");
    }
}
