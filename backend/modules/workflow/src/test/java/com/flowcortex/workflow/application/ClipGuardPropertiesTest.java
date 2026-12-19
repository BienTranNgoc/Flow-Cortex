package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class ClipGuardPropertiesTest {

    private static ClipGuardProperties with(String provider, String blocked, int dailyRuns) {
        return new ClipGuardProperties(provider, blocked, dailyRuns, "");
    }

    @Test
    void trimmedCaseInsensitiveH3IsActive() {
        assertThat(with(" H3 ", "", 5).active()).isTrue();
        assertThat(with("h3", "", 5).active()).isTrue();
    }

    @Test
    void fixtureBlankAndNullAreInactive() {
        assertThat(with("fixture", "", 5).active()).isFalse();
        assertThat(with("  ", "", 5).active()).isFalse();
        assertThat(with(null, "", 5).active()).isFalse();
    }

    @Test
    void configuredListIsParsedUpperCase() {
        assertThat(with("h3", "de, kr", 5).blocked()).isEqualTo(Set.of("DE", "KR"));
    }

    @Test
    void defaultListIsUsAndGbAndKrAndTheTwentySevenEuStates() {
        assertThat(with("h3", "", 5).blocked()).containsExactlyInAnyOrder(
                "US", "GB", "KR",
                "AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI", "FR", "DE", "GR", "HU", "IE", "IT", "LV", "LT",
                "LU", "MT", "NL", "PL", "PT", "RO", "SK", "SI", "ES", "SE");
    }

    @Test
    void zeroOrLessTurnsTheLimitOff() {
        assertThat(with("h3", "", 0).limitOn()).isFalse();
        assertThat(with("h3", "", -1).limitOn()).isFalse();
        assertThat(with("h3", "", 5).limitOn()).isTrue();
    }
}
