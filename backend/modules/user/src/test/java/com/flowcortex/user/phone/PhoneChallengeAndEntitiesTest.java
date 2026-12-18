package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.phone.PhoneChallenge.Purpose;
import com.flowcortex.user.phone.PhoneChallenge.PurposeConverter;
import com.flowcortex.user.phone.PhoneSendLimits.IpLimit;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class PhoneChallengeAndEntitiesTest {

    private static final Instant NOW = Instant.parse("2026-10-16T08:00:00Z");

    @Test
    void phoneChallengeStateAndPurposeConverter() {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        PhoneChallenge challenge = new PhoneChallenge(id, userId, "+84912345678", "hash",
                NOW.plusSeconds(300), NOW);

        assertThat(challenge.getId()).isEqualTo(id);
        assertThat(challenge.getUserId()).isEqualTo(userId);
        assertThat(challenge.getPhoneE164()).isEqualTo("+84912345678");
        assertThat(challenge.getCodeHash()).isEqualTo("hash");
        assertThat(challenge.getAttempts()).isZero();
        assertThat(challenge.getExpiresAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(challenge.getConsumedAt()).isNull();
        assertThat(challenge.getInvalidatedAt()).isNull();
        assertThat(challenge.getCreatedAt()).isEqualTo(NOW);
        assertThat(challenge.getPurpose()).isEqualTo(Purpose.VERIFY);
        assertThat(challenge.getPriorPhoneE164()).isNull();
        assertThat(challenge.getUndoUntil()).isNull();
        assertThat(challenge.getRevertedAt()).isNull();
        assertThat(challenge.isLocked()).isFalse();
        assertThat(challenge.isOpen()).isTrue();
        assertThat(challenge.isExpired(NOW.plusSeconds(300))).isFalse();
        assertThat(challenge.isExpired(NOW.plusSeconds(301))).isTrue();

        PurposeConverter converter = new PurposeConverter();
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToDatabaseColumn(Purpose.CHANGE)).isEqualTo("change");
        assertThat(converter.convertToEntityAttribute(null)).isNull();
        assertThat(converter.convertToEntityAttribute("verify")).isEqualTo(Purpose.VERIFY);
    }

    @Test
    void userPhoneAndOutboxEntryAccessors() {
        UUID userId = UUID.randomUUID();
        UserPhone phone = new UserPhone(userId, "+84912345678", null);
        assertThat(phone.getUserId()).isEqualTo(userId);
        assertThat(phone.isVerified()).isFalse();
        phone.verify("+84987654321", NOW);
        assertThat(phone.isVerified()).isTrue();
        assertThat(phone.getPhoneE164()).isEqualTo("+84987654321");
        assertThat(phone.getVerifiedAt()).isEqualTo(NOW);

        SmsOutboxEntry entry = new SmsOutboxEntry();
        assertThat(entry.getId()).isNull();
        PhoneChallenge emptyChallenge = new PhoneChallenge();
        assertThat(emptyChallenge.getId()).isNull();
        UserPhone emptyPhone = new UserPhone();
        assertThat(emptyPhone.getUserId()).isNull();
    }

    @Test
    void retentionPropertiesAndSendLimitsValidation() {
        assertThatThrownBy(() -> new PhoneRetentionProperties(Duration.ofHours(23), Duration.ofDays(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PhoneRetentionProperties(Duration.ofDays(1), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PhoneRetentionProperties(Duration.ofDays(1), Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);

        PhoneRetentionProperties valid = new PhoneRetentionProperties(null, null);
        assertThat(valid.sendAttempts()).isNull();

        assertThatThrownBy(() -> new IpLimit(10, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IpLimit(10, Duration.ofSeconds(-1))).isInstanceOf(IllegalArgumentException.class);

        PhoneSendLimits limits = new PhoneSendLimits(null, 5, 3, new IpLimit(10, null), 3, 500);
        assertThat(limits.allowedCountryCodes()).isNull();
    }

    @Test
    void telemetryExceptionsKeepaliveAndConfigs() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        PhoneTelemetry phoneTelemetry = new PhoneTelemetry(meters);
        phoneTelemetry.send("sent");
        phoneTelemetry.verify("verified");
        phoneTelemetry.gateBlocked();
        phoneTelemetry.change("start", "sent");

        assertThat(meters.counter(PhoneTelemetry.SEND, "outcome", "sent").count()).isEqualTo(1.0);
        assertThat(meters.counter(PhoneTelemetry.VERIFY, "outcome", "verified").count()).isEqualTo(1.0);
        assertThat(meters.counter(PhoneTelemetry.GATE_BLOCKED).count()).isEqualTo(1.0);

        SmsCarrierTelemetry carrierTelemetry = new SmsCarrierTelemetry(meters);
        carrierTelemetry.lowBalance();
        assertThat(meters.counter(SmsCarrierTelemetry.LOW_BALANCE).count()).isEqualTo(1.0);

        PhoneVerificationRequiredException ex = new PhoneVerificationRequiredException();
        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(ex.getBody().getProperties()).containsEntry("code", "PHONE_VERIFICATION_REQUIRED");

        VietguysTokenStore tokenStore = mock(VietguysTokenStore.class);
        VietguysTokenKeepalive keepalive = new VietguysTokenKeepalive(tokenStore);
        assertThat(keepalive.name()).isEqualTo("user.vietguys-token-keepalive");
        assertThat(keepalive.interval()).isEqualTo(Duration.ofHours(6));

        when(tokenStore.credentialState()).thenReturn(VietguysTokenStore.UNSEEDED);
        keepalive.run();
        verify(tokenStore, never()).accessToken();

        when(tokenStore.credentialState()).thenReturn(VietguysTokenStore.ACTIVE);
        keepalive.run();
        verify(tokenStore).accessToken();

        assertThat(new PhoneGateWebConfig().phoneGateInterceptor(mock(PhoneGate.class), phoneTelemetry)).isNotNull();
        assertThat(new PhoneGateConfig(false, false)).isNotNull();
        assertThat(new PhoneGateConfig(true, true)).isNotNull();
        assertThatThrownBy(() -> new PhoneGateConfig(true, false)).isInstanceOf(IllegalStateException.class);
    }
}
