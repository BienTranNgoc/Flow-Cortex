package com.flowcortex.user.emailconfirm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.servlet.LocaleResolver;

class EmailConfirmExtrasTest {

    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

    @Test
    void registrationProblemHandlerFormatsBothExceptions() {
        MessageSource messages = mock(MessageSource.class);
        LocaleResolver localeResolver = mock(LocaleResolver.class);
        RegistrationProblemHandler handler = new RegistrationProblemHandler(messages, localeResolver);
        MockHttpServletRequest req = new MockHttpServletRequest();
        when(localeResolver.resolveLocale(req)).thenReturn(Locale.ENGLISH);

        EmailNotConfirmedException unconfirmed = new EmailNotConfirmedException();
        when(messages.getMessage(unconfirmed.getDetail(), Locale.ENGLISH)).thenReturn("Confirm your email");
        ProblemDetail p1 = handler.handleEmailNotConfirmed(unconfirmed, req);
        assertThat(p1.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(p1.getProperties()).containsEntry("code", EmailNotConfirmedException.CODE);

        RegistrationConflictException conflict = RegistrationConflictException.emailTaken();
        when(messages.getMessage(conflict.getDetail(), Locale.ENGLISH)).thenReturn("Email taken");
        ProblemDetail p2 = handler.handleRegistrationConflict(conflict, req);
        assertThat(p2.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(p2.getDetail()).isEqualTo("Email taken");
    }

    @Test
    void propertiesValidationAndTokenAccessors() {
        Duration ok = Duration.ofHours(1);
        assertThatThrownBy(() -> new EmailConfirmationProperties(true, Duration.ZERO, ok, ok, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EmailConfirmationProperties(true, ok, Duration.ofSeconds(-1), ok, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EmailConfirmationProperties(true, ok, ok, ok, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EmailConfirmationProperties(true, ok, ok, ok,
                EmailConfirmationProperties.MAX_PURGE_BATCH_SIZE + 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new EmailConfirmationProperties(true, null, null, null, 10).purgeBatchSize()).isEqualTo(10);

        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        EmailConfirmationToken token = new EmailConfirmationToken(id, userId, EmailLinkPurpose.EMAIL_CONFIRM,
                "hash", NOW, NOW.plusSeconds(60));
        assertThat(token.getId()).isEqualTo(id);
        assertThat(token.getUserId()).isEqualTo(userId);
        assertThat(token.getTokenHash()).isEqualTo("hash");
        assertThat(token.getUsedAt()).isNull();
        assertThat(token.getCreatedAt()).isEqualTo(NOW);
        assertThat(new EmailConfirmationToken().getId()).isNull();
    }

    @Test
    void unconfirmedAccountPurgeJobPurgesBatchesUntilShortBatch() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        EmailConfirmationProperties props = new EmailConfirmationProperties(true, Duration.ofHours(24),
                Duration.ofHours(72), Duration.ofMinutes(30), 2);
        UnconfirmedAccountPurgeJob job = new UnconfirmedAccountPurgeJob(jdbc, props,
                Clock.fixed(NOW, ZoneOffset.UTC), txManager, Duration.ofMinutes(15));

        assertThat(job.name()).isEqualTo("user.unconfirmed-account-purge");
        assertThat(job.interval()).isEqualTo(Duration.ofMinutes(15));

        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        when(jdbc.queryForList(any(String.class), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(u1, u2))
                .thenReturn(List.of());
        when(jdbc.update(any(String.class), any(SqlParameterSource.class))).thenReturn(2);

        job.run();

        verify(jdbc).update(any(String.class), any(SqlParameterSource.class));
    }
}
