package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.phone.PhoneVerificationService.Result;
import com.flowcortex.user.phone.PhoneVerificationService.Verification;
import com.flowcortex.user.phone.SmsMessage.Kind;
import com.flowcortex.user.phone.SmsSendFailure.Reason;
import com.flowcortex.user.phone.VietguysHttp.Answer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

class PhoneEdgeCasesTest {

    @Test
    void refusalOfHandlesChangeOutcomesAndVerifiedThrows() {
        assertThat(PhoneVerificationService.refusalOf(new Verification(Result.WRONG, "+84912345678", 3)))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThat(PhoneVerificationService.refusalOf(new Verification(Result.LOCKED, "+84912345678", 0)))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThat(PhoneVerificationService.refusalOf(new Verification(Result.EXPIRED, "+84912345678", 0)))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThat(PhoneVerificationService.refusalOf(new Verification(Result.STALE, "+84912345678", 0)))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThat(PhoneVerificationService.refusalOf(new Verification(Result.ALREADY_VERIFIED, null, 0)))
                .isInstanceOf(PhoneConflictException.class);
        assertThat(PhoneVerificationService.refusalOf(new Verification(Result.NO_PENDING_CHANGE, null, 0)))
                .isInstanceOf(PhoneConflictException.class);
        assertThat(PhoneVerificationService.refusalOf(new Verification(Result.NOT_VERIFIED, null, 0)))
                .isInstanceOf(PhoneConflictException.class);
        assertThat(PhoneVerificationService.refusalOf(new Verification(Result.SAME_NUMBER, null, 0)))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThat(PhoneVerificationService.refusalOf(new Verification(Result.NUMBER_TAKEN, null, 0)))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> PhoneVerificationService.refusalOf(new Verification(Result.VERIFIED, null, 0)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void isVerifiedNumberTakenChecksNestedCauseMessage() {
        assertThat(PhoneVerificationService.isVerifiedNumberTaken(new DataIntegrityViolationException("plain")))
                .isFalse();
        assertThat(PhoneVerificationService.isVerifiedNumberTaken(
                new DataIntegrityViolationException("x", new SQLException((String) null))))
                .isFalse();
        assertThat(PhoneVerificationService.isVerifiedNumberTaken(
                new DataIntegrityViolationException("x", new SQLException("uq_user_phone_verified_number"))))
                .isTrue();
    }

    @Test
    void vietguysSmsSenderHandlesRenderFailureTokenRuntimeFailureHttpExceptionAndConfigRejected() {
        VietguysHttp http = mock(VietguysHttp.class);
        VietguysTokenStore tokens = mock(VietguysTokenStore.class);
        SmsTemplates templates = mock(SmsTemplates.class);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        VietguysSmsSender sender = new VietguysSmsSender(http, tokens, templates,
                URI.create("https://sms.example.test/api"), "u", "BRAND", new SmsCarrierTelemetry(meters));

        SmsMessage msg = new SmsMessage("+84912345678", Kind.OTP, "123456", Locale.ENGLISH, "bid-1");

        when(templates.render(msg))
                .thenThrow(new IllegalStateException("template-err"))
                .thenReturn("Your code is 123456");
        assertThatThrownBy(() -> sender.send(msg))
                .isInstanceOfSatisfying(SmsSendFailure.class, f -> assertThat(f.reason()).isEqualTo(Reason.UNAVAILABLE));
        when(tokens.accessToken())
                .thenThrow(new IllegalStateException("db-err"))
                .thenReturn("tok-1");
        assertThatThrownBy(() -> sender.send(msg))
                .isInstanceOfSatisfying(SmsSendFailure.class, f -> assertThat(f.reason()).isEqualTo(Reason.UNAVAILABLE));

        when(http.post(any(), anyMap(), anyString(), any()))
                .thenThrow(new RuntimeException("stream-err"))
                .thenReturn(new Answer(200, "{\"error\":1,\"error_code\":-1}".getBytes(StandardCharsets.UTF_8)));
        assertThat(sender.send(msg)).isEqualTo(SmsDelivery.UNCONFIRMED);

        assertThatThrownBy(() -> sender.send(msg))
                .isInstanceOfSatisfying(SmsSendFailure.class, f -> assertThat(f.reason()).isEqualTo(Reason.UNAVAILABLE));
    }

    @Test
    void phoneNumbersAndChallengeOpenLockedBranches() {
        assertThat(PhoneNumbers.normalize(null)).isEmpty();
        assertThat(PhoneNumbers.normalize("invalid")).isEmpty();

        Instant now = Instant.parse("2026-10-16T08:00:00Z");
        PhoneChallenge consumed = new PhoneChallenge(UUID.randomUUID(), UUID.randomUUID(), "+84912345678", "h",
                now.plusSeconds(60), now);
        ReflectionTestUtils.setField(consumed, "consumedAt", now);
        assertThat(consumed.isOpen()).isFalse();

        PhoneChallenge invalidated = new PhoneChallenge(UUID.randomUUID(), UUID.randomUUID(), "+84912345678", "h",
                now.plusSeconds(60), now);
        ReflectionTestUtils.setField(invalidated, "invalidatedAt", now);
        assertThat(invalidated.isOpen()).isFalse();

        PhoneChallenge locked = new PhoneChallenge(UUID.randomUUID(), UUID.randomUUID(), "+84912345678", "h",
                now.plusSeconds(60), now);
        ReflectionTestUtils.setField(locked, "attempts", PhoneChallenge.MAX_ATTEMPTS);
        assertThat(locked.isLocked()).isTrue();
        assertThat(locked.isOpen()).isFalse();

        assertThatThrownBy(() -> new SmsMessage("+84912345678", Kind.OTP, "   ", Locale.ENGLISH, "bid"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SmsMessage("+84912345678", Kind.PHONE_CHANGED, "123456", Locale.ENGLISH, "bid"))
                .isInstanceOf(IllegalArgumentException.class);

        PhoneNumberHasher unconfiguredNull = new PhoneNumberHasher(new PhoneHashProperties(null), false);
        assertThat(unconfiguredNull.configured()).isFalse();
        assertThatThrownBy(() -> unconfiguredNull.hash("+84912345678")).isInstanceOf(IllegalStateException.class);
        assertThat(new PhoneNumberHasher(new PhoneHashProperties("   "), false).configured()).isFalse();
    }
}
