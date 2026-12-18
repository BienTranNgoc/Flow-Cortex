package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.mail.api.MailOutcome;
import com.flowcortex.mail.api.MailRecipientDirectory;
import com.flowcortex.mail.api.Mailer;
import com.flowcortex.mail.api.OutgoingMail;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.RequestLocale;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.StepUpProofs;
import com.flowcortex.user.api.StepUpPurpose;
import com.flowcortex.user.application.AuditEventWriter;
import com.flowcortex.user.application.AuthEventType;
import com.flowcortex.user.phone.PhoneChallenge.Purpose;
import com.flowcortex.user.phone.PhoneVerificationService.Result;
import com.flowcortex.user.phone.PhoneVerificationService.SentCode;
import com.flowcortex.user.phone.PhoneVerificationService.Verification;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

class PhoneChangeServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-16T08:00:00Z");
    private static final String OLD_PHONE = "+84912345678";
    private static final String NEW_PHONE = "+84987654321";
    private static final String IP = "203.0.113.7";
    private static final String UA = "TestAgent/1.0";

    private final StepUpProofs stepUpProofs = mock(StepUpProofs.class);
    private final PhoneVerificationService verification = mock(PhoneVerificationService.class);
    private final PhoneChallengeRepository challenges = mock(PhoneChallengeRepository.class);
    private final UserPhoneRepository phones = mock(UserPhoneRepository.class);
    private final SmsSender smsSender = mock(SmsSender.class);
    private final Mailer mailer = mock(Mailer.class);
    private final MailRecipientDirectory recipients = mock(MailRecipientDirectory.class);
    private final TaskExecutor mailExecutor = Runnable::run;
    private final AuditEventWriter audit = mock(AuditEventWriter.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final PhoneTelemetry telemetry = new PhoneTelemetry(meters);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final RequestLocale requestLocale = mock(RequestLocale.class);

    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setup() {
        when(verification.now()).thenReturn(NOW);
        when(requestLocale.current()).thenReturn(Locale.ENGLISH);
    }

    private PhoneChangeService service(SmsSender sender, TaskExecutor executor) {
        @SuppressWarnings("unchecked")
        ObjectProvider<SmsSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        return new PhoneChangeService(stepUpProofs, verification, challenges, phones, provider, mailer,
                recipients, executor, audit, telemetry, jdbc, txManager, requestLocale);
    }

    private PhoneChangeService service() {
        return service(smsSender, mailExecutor);
    }

    @Test
    void startRejectsInvalidPhoneNumber() {
        assertThatThrownBy(() -> service().start(userId, "123", "proof", IP))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void startSendsChallengeWhenVerifiedAndDifferentNumber() {
        when(phones.findById(userId)).thenReturn(Optional.of(new UserPhone(userId, OLD_PHONE, NOW.minusSeconds(60))));
        SentCode expected = new SentCode("+84 9•• ••• 321", 60, NOW.plusSeconds(300));
        when(verification.sendChallenge(userId, NEW_PHONE, IP, Purpose.CHANGE)).thenReturn(expected);

        SentCode result = service().start(userId, "0987654321", "proof-1", IP);

        verify(stepUpProofs).consume(userId, StepUpPurpose.PHONE_CHANGE, "proof-1");
        assertThat(result).isEqualTo(expected);
        assertThat(meters.counter(PhoneTelemetry.CHANGE, "step", "start", "outcome", "sent").count()).isEqualTo(1.0);
    }

    @Test
    void startRefusesWhenNotVerified() {
        when(phones.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().start(userId, NEW_PHONE, "proof", IP))
                .isInstanceOf(PhoneConflictException.class);
        assertThat(meters.counter(PhoneTelemetry.CHANGE, "step", "start", "outcome", "phone_not_verified").count())
                .isEqualTo(1.0);
    }

    @Test
    void startRefusesWhenSameNumber() {
        when(phones.findById(userId)).thenReturn(Optional.of(new UserPhone(userId, OLD_PHONE, NOW)));

        assertThatThrownBy(() -> service().start(userId, OLD_PHONE, "proof", IP))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThat(meters.counter(PhoneTelemetry.CHANGE, "step", "start", "outcome", "phone_same_number").count())
                .isEqualTo(1.0);
    }

    @Test
    void startRecordsOutcomeWhenSendChallengeThrowsConflictOrUnexpected() {
        when(phones.findById(userId)).thenReturn(Optional.of(new UserPhone(userId, OLD_PHONE, NOW)));
        when(verification.sendChallenge(userId, NEW_PHONE, IP, Purpose.CHANGE))
                .thenThrow(new ConflictException(new LocalizedMessage("taken")))
                .thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> service().start(userId, NEW_PHONE, "proof", IP))
                .isInstanceOf(ConflictException.class);
        assertThat(meters.counter(PhoneTelemetry.CHANGE, "step", "start", "outcome", "number_taken").count())
                .isEqualTo(1.0);

        assertThatThrownBy(() -> service().start(userId, NEW_PHONE, "proof", IP))
                .isInstanceOf(IllegalStateException.class);
        assertThat(meters.counter(PhoneTelemetry.CHANGE, "step", "start", "outcome", "error").count())
                .isEqualTo(1.0);
    }

    @Test
    void verifySwapsNumberAndSendsNotices() {
        UUID challengeId = UUID.randomUUID();
        PhoneChallenge challenge = new PhoneChallenge(challengeId, userId, NEW_PHONE, "hash", NOW.plusSeconds(300),
                NOW, Purpose.CHANGE);
        UserPhone userPhone = new UserPhone(userId, OLD_PHONE, NOW.minusSeconds(3600));

        when(challenges.findFirstByUserIdAndPurposeAndConsumedAtIsNullAndInvalidatedAtIsNullOrderByCreatedAtDesc(
                userId, Purpose.CHANGE)).thenReturn(Optional.of(challenge));
        when(verification.refuseUnlessRight(userId, challenge, "123456", NOW)).thenReturn(Optional.empty());
        when(phones.findById(userId)).thenReturn(Optional.of(userPhone));
        when(phones.existsByPhoneE164AndVerifiedAtIsNotNullAndUserIdNot(NEW_PHONE, userId)).thenReturn(false);
        when(challenges.consume(challengeId, NOW)).thenReturn(1);
        when(challenges.markChanged(challengeId, OLD_PHONE, NOW.plus(PhoneChangeService.UNDO_WINDOW))).thenReturn(1);
        when(recipients.emailOf(userId)).thenReturn(Optional.of("user@example.com"));
        when(mailer.send(any(OutgoingMail.class))).thenReturn(MailOutcome.SENT);

        service().verify(userId, "123456", IP, UA);

        assertThat(userPhone.getPhoneE164()).isEqualTo(NEW_PHONE);
        assertThat(userPhone.getVerifiedAt()).isEqualTo(NOW);
        verify(phones).saveAndFlush(userPhone);
        verify(audit).write(eq(AuthEventType.PHONE_CHANGED), eq(userId), eq(IP), eq(UA), any());
        verify(smsSender).send(any(SmsMessage.class));
        verify(mailer).send(any(OutgoingMail.class));
        assertThat(meters.counter(PhoneTelemetry.CHANGE, "step", "verify", "outcome", "changed").count())
                .isEqualTo(1.0);
    }

    @Test
    void verifyHandlesNoticeFailuresGracefully() {
        UUID challengeId = UUID.randomUUID();
        PhoneChallenge challenge = new PhoneChallenge(challengeId, userId, NEW_PHONE, "hash", NOW.plusSeconds(300),
                NOW, Purpose.CHANGE);
        UserPhone userPhone = new UserPhone(userId, OLD_PHONE, NOW.minusSeconds(3600));

        when(challenges.findFirstByUserIdAndPurposeAndConsumedAtIsNullAndInvalidatedAtIsNullOrderByCreatedAtDesc(
                userId, Purpose.CHANGE)).thenReturn(Optional.of(challenge));
        when(verification.refuseUnlessRight(userId, challenge, "123456", NOW)).thenReturn(Optional.empty());
        when(phones.findById(userId))
                .thenAnswer(inv -> Optional.of(new UserPhone(userId, OLD_PHONE, NOW.minusSeconds(3600))));
        when(challenges.consume(challengeId, NOW)).thenReturn(1);
        when(challenges.markChanged(eq(challengeId), eq(OLD_PHONE), any())).thenReturn(1);

        when(recipients.emailOf(userId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of("user@example.com"))
                .thenReturn(Optional.of("user@example.com"))
                .thenThrow(new RuntimeException("lookup-fail"))
                .thenReturn(Optional.of("user@example.com"));

        service(null, mailExecutor).verify(userId, "123456", IP, UA);

        when(smsSender.send(any())).thenThrow(new RuntimeException("sms-fail"));
        when(mailer.send(any())).thenReturn(MailOutcome.FAILED);
        service(smsSender, mailExecutor).verify(userId, "123456", IP, UA);

        when(mailer.send(any())).thenThrow(new RuntimeException("mail-fail"));
        service(smsSender, mailExecutor).verify(userId, "123456", IP, UA);

        TaskExecutor rejectingExecutor = cmd -> {
            throw new TaskRejectedException("full");
        };
        service(smsSender, rejectingExecutor).verify(userId, "123456", IP, UA);

        service(smsSender, rejectingExecutor).verify(userId, "123456", IP, UA);
    }

    @Test
    void verifyRefusesWhenNoPendingChangeOrWrongCodeOrInvalidState() {
        when(challenges.findFirstByUserIdAndPurposeAndConsumedAtIsNullAndInvalidatedAtIsNullOrderByCreatedAtDesc(
                userId, Purpose.CHANGE)).thenReturn(Optional.empty());
        when(challenges.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(userId, Purpose.CHANGE))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().verify(userId, "123456", IP, UA))
                .isInstanceOf(LocalizedStatusException.class);

        UUID challengeId = UUID.randomUUID();
        PhoneChallenge challenge = new PhoneChallenge(challengeId, userId, NEW_PHONE, "hash", NOW.plusSeconds(300),
                NOW, Purpose.CHANGE);
        when(challenges.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(userId, Purpose.CHANGE))
                .thenReturn(Optional.of(challenge));
        when(verification.refuseUnlessRight(userId, challenge, "000000", NOW))
                .thenReturn(Optional.of(new Verification(Result.WRONG, NEW_PHONE, 4)));

        assertThatThrownBy(() -> service().verify(userId, "000000", IP, UA))
                .isInstanceOf(UnprocessableEntityException.class);

        when(verification.refuseUnlessRight(userId, challenge, "123456", NOW)).thenReturn(Optional.empty());
        when(phones.findById(userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service().verify(userId, "123456", IP, UA))
                .isInstanceOf(PhoneConflictException.class);

        when(phones.findById(userId)).thenReturn(Optional.of(new UserPhone(userId, NEW_PHONE, NOW)));
        assertThatThrownBy(() -> service().verify(userId, "123456", IP, UA))
                .isInstanceOf(UnprocessableEntityException.class);

        when(phones.findById(userId)).thenReturn(Optional.of(new UserPhone(userId, OLD_PHONE, NOW)));
        when(phones.existsByPhoneE164AndVerifiedAtIsNotNullAndUserIdNot(NEW_PHONE, userId)).thenReturn(true);
        assertThatThrownBy(() -> service().verify(userId, "123456", IP, UA))
                .isInstanceOf(ConflictException.class);

        when(phones.existsByPhoneE164AndVerifiedAtIsNotNullAndUserIdNot(NEW_PHONE, userId)).thenReturn(false);
        when(challenges.consume(challengeId, NOW)).thenReturn(0);
        when(verification.lockedOrStale(challengeId)).thenReturn(Result.STALE);
        assertThatThrownBy(() -> service().verify(userId, "123456", IP, UA))
                .isInstanceOf(UnprocessableEntityException.class);

        when(challenges.consume(challengeId, NOW)).thenReturn(1);
        when(challenges.markChanged(eq(challengeId), eq(OLD_PHONE), any())).thenReturn(0);
        assertThatThrownBy(() -> service().verify(userId, "123456", IP, UA))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void verifyMapsUniqueViolationToNumberTakenAndRethrowsOthers() {
        UUID challengeId = UUID.randomUUID();
        PhoneChallenge challenge = new PhoneChallenge(challengeId, userId, NEW_PHONE, "hash", NOW.plusSeconds(300),
                NOW, Purpose.CHANGE);
        UserPhone userPhone = new UserPhone(userId, OLD_PHONE, NOW);
        when(challenges.findFirstByUserIdAndPurposeAndConsumedAtIsNullAndInvalidatedAtIsNullOrderByCreatedAtDesc(
                userId, Purpose.CHANGE)).thenReturn(Optional.of(challenge));
        when(verification.refuseUnlessRight(userId, challenge, "123456", NOW)).thenReturn(Optional.empty());
        when(phones.findById(userId)).thenAnswer(inv -> Optional.of(new UserPhone(userId, OLD_PHONE, NOW)));
        when(challenges.consume(challengeId, NOW)).thenReturn(1);

        SQLException uniqueViolation = new SQLException("uq_user_phone_verified_number", "23505");
        doThrow(new DataIntegrityViolationException("dup", uniqueViolation)).when(phones).saveAndFlush(any());

        assertThatThrownBy(() -> service().verify(userId, "123456", IP, UA))
                .isInstanceOf(ConflictException.class);

        SQLException otherSql = new SQLException("other", "23503");
        doThrow(new DataIntegrityViolationException("fk", otherSql)).when(phones).saveAndFlush(any());

        assertThatThrownBy(() -> service().verify(userId, "123456", IP, UA))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void cancelRevertsNumberAndSendsNotices() {
        UUID challengeId = UUID.randomUUID();
        PhoneChallenge change = mock(PhoneChallenge.class);
        when(change.getId()).thenReturn(challengeId);
        when(change.getPhoneE164()).thenReturn(NEW_PHONE);
        when(change.getPriorPhoneE164()).thenReturn(OLD_PHONE);

        when(challenges.findLatestUndoable(userId, NOW)).thenReturn(Optional.of(change));
        when(phones.findById(userId)).thenReturn(Optional.of(new UserPhone(userId, NEW_PHONE, NOW)));
        when(phones.existsByPhoneE164AndVerifiedAtIsNotNullAndUserIdNot(OLD_PHONE, userId)).thenReturn(false);
        when(phones.restoreNumber(userId, NEW_PHONE, OLD_PHONE, NOW)).thenReturn(1);
        when(challenges.markReverted(challengeId, NOW)).thenReturn(1);

        service().cancel(userId, IP, UA);

        verify(audit).write(eq(AuthEventType.PHONE_CHANGE_REVERTED), eq(userId), eq(IP), eq(UA), any());
        verify(smsSender, org.mockito.Mockito.times(2)).send(any(SmsMessage.class));
        assertThat(meters.counter(PhoneTelemetry.CHANGE, "step", "cancel", "outcome", "reverted").count())
                .isEqualTo(1.0);
    }

    @Test
    void cancelRefusesAllInvalidStatesAndHandlesUniqueViolation() {
        when(challenges.findLatestUndoable(userId, NOW)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service().cancel(userId, IP, UA))
                .isInstanceOf(PhoneConflictException.class);

        UUID challengeId = UUID.randomUUID();
        PhoneChallenge change = mock(PhoneChallenge.class);
        when(change.getId()).thenReturn(challengeId);
        when(change.getPhoneE164()).thenReturn(NEW_PHONE);
        when(change.getPriorPhoneE164()).thenReturn(OLD_PHONE);
        when(challenges.findLatestUndoable(userId, NOW)).thenReturn(Optional.of(change));

        when(phones.findById(userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service().cancel(userId, IP, UA))
                .isInstanceOf(PhoneConflictException.class);

        when(phones.findById(userId)).thenReturn(Optional.of(new UserPhone(userId, NEW_PHONE, NOW)));
        when(phones.existsByPhoneE164AndVerifiedAtIsNotNullAndUserIdNot(OLD_PHONE, userId)).thenReturn(true);
        assertThatThrownBy(() -> service().cancel(userId, IP, UA))
                .isInstanceOf(PhoneConflictException.class);

        when(phones.existsByPhoneE164AndVerifiedAtIsNotNullAndUserIdNot(OLD_PHONE, userId)).thenReturn(false);
        when(phones.restoreNumber(userId, NEW_PHONE, OLD_PHONE, NOW)).thenReturn(0);
        assertThatThrownBy(() -> service().cancel(userId, IP, UA))
                .isInstanceOf(PhoneConflictException.class);

        when(phones.restoreNumber(userId, NEW_PHONE, OLD_PHONE, NOW)).thenReturn(1);
        when(challenges.markReverted(challengeId, NOW)).thenReturn(0);
        assertThatThrownBy(() -> service().cancel(userId, IP, UA))
                .isInstanceOf(IllegalStateException.class);

        SQLException uniqueViolation = new SQLException("uq_user_phone_verified_number", "23505");
        SQLException otherSql = new SQLException("other", "23503");
        when(phones.restoreNumber(userId, NEW_PHONE, OLD_PHONE, NOW))
                .thenThrow(new DataIntegrityViolationException("dup", uniqueViolation))
                .thenThrow(new DataIntegrityViolationException("fk", otherSql));
        assertThatThrownBy(() -> service().cancel(userId, IP, UA))
                .isInstanceOf(PhoneConflictException.class);
        assertThatThrownBy(() -> service().cancel(userId, IP, UA))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
