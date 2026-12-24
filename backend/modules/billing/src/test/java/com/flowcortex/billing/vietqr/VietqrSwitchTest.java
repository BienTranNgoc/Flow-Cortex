package com.flowcortex.billing.vietqr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class VietqrSwitchTest {

    private static final String PREFIX = "flowcortex.billing.vietqr-simulation.";

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(VietqrConfig.class)
            .withBean(VietqrOrderRepository.class, () -> mock(VietqrOrderRepository.class))
            .withBean(Clock.class, Clock::systemUTC);

    private ApplicationContextRunner profile(String name) {
        return context.withInitializer(c -> c.getEnvironment().setActiveProfiles(name));
    }

    @Test
    void theSimulationIsOffByDefaultWithAFifteenMinuteLifetime() {
        context.run(c -> {
            assertThat(c).hasNotFailed().doesNotHaveBean(VietqrSimulatedProvider.class);
            VietqrProperties properties = c.getBean(VietqrProperties.class);
            assertThat(properties.enabled()).isFalse();
            assertThat(properties.orderLifetime()).isEqualTo(Duration.ofMinutes(15));
            assertThat(properties.allowedEmails()).isEmpty();
        });
    }

    @Test
    void switchedOnInDevItStarts() {
        profile("dev").withPropertyValues(PREFIX + "enabled=true")
                .run(c -> assertThat(c).hasSingleBean(VietqrSimulatedProvider.class));
    }

    @Test
    void switchedOnOutsideDevWithABlankListItStarts() {
        profile("prod").withPropertyValues(PREFIX + "enabled=true", PREFIX + "allowed-emails=").run(c -> {
            assertThat(c).hasSingleBean(VietqrSimulatedProvider.class);
            assertThat(c.getBean(VietqrProperties.class).allowedEmails()).isEmpty();
        });
    }

    @Test
    void theListIsTrimmedAndLowerCasedWithoutBlankEntries() {
        context.withPropertyValues(PREFIX + "allowed-emails= A@Example.com ,, b@example.com,,")
                .run(c -> assertThat(c.getBean(VietqrProperties.class).allowedEmails())
                        .containsExactly("a@example.com", "b@example.com"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "-PT1M"})
    void aLifetimeThatIsNotPositiveIsRefused(String lifetime) {
        profile("prod").withPropertyValues(PREFIX + "enabled=true", PREFIX + "order-lifetime=" + lifetime)
                .run(c -> assertThat(c).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("FLOWCORTEX_BILLING_VIETQR_ORDER_LIFETIME"));
    }
}
