package com.flowcortex.billing.vietqr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.provider.PaymentProviders;
import com.flowcortex.user.api.UserDirectory;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class SimulatedPaymentAccessTest {

    private static final UUID MEMBER = UUID.randomUUID();
    private static final List<String> LIST = List.of(" Listed@Example.com ", "", "other@example.com");

    private final UserDirectory users = mock(UserDirectory.class);

    private SimulatedPaymentAccess access(boolean enabled, String profile, List<String> emails) {
        PaymentProviders providers = new PaymentProviders(enabled
                ? List.of(new VietqrSimulatedProvider(mock(VietqrOrderRepository.class), Clock.systemUTC()))
                : List.of());
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profile);
        return new SimulatedPaymentAccess(providers, new VietqrProperties(enabled, null, emails), environment, users);
    }

    private void emailIs(String email) {
        when(users.findEmailsByIds(List.of(MEMBER))).thenReturn(Map.of(MEMBER, email));
    }

    @Test
    void switchedOffNobodyPaysInAnyProfile() {
        for (String profile : List.of("dev", "prod")) {
            assertThat(access(false, profile, LIST).openTo(MEMBER)).isFalse();
            assertThat(access(false, profile, LIST).openTo(null)).isFalse();
        }
        verifyNoInteractions(users);
    }

    @Test
    void inDevEverybodyPaysAndTheListIsNotRead() {
        assertThat(access(true, "dev", LIST).openTo(MEMBER)).isTrue();
        assertThat(access(true, "dev", List.of()).openTo(null)).isTrue();
        verifyNoInteractions(users);
    }

    @Test
    void outsideDevAnEmptyOrBlankListLetsNobodyPayWithoutALookup() {
        assertThat(access(true, "prod", null).openTo(MEMBER)).isFalse();
        assertThat(access(true, "prod", List.of(" ", "")).openTo(MEMBER)).isFalse();
        verifyNoInteractions(users);
    }

    @Test
    void outsideDevAListedEmailPaysWhateverItsCaseAndSpaces() {
        for (String email : List.of("listed@example.com", "LISTED@example.com", " Listed@Example.com ")) {
            emailIs(email);
            assertThat(access(true, "prod", LIST).openTo(MEMBER)).as(email).isTrue();
        }
    }

    @Test
    void outsideDevAnUnlistedEmailAnUnknownMemberAndAGuestDoNotPay() {
        SimulatedPaymentAccess access = access(true, "prod", LIST);

        emailIs("unlisted@example.com");
        assertThat(access.openTo(MEMBER)).isFalse();
        when(users.findEmailsByIds(List.of(MEMBER))).thenReturn(Map.of());
        assertThat(access.openTo(MEMBER)).isFalse();
        assertThat(access.openTo(null)).isFalse();
    }
}
