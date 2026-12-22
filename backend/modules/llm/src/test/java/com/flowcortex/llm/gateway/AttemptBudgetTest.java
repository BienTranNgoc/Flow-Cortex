package com.flowcortex.llm.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class AttemptBudgetTest {

    private static final Duration CALL = Duration.ofSeconds(60);

    @Test
    void noDeadlineMeansTheCallTimeout() {
        assertThat(AttemptBudget.attempt(CALL, null, Duration.ofSeconds(500))).contains(CALL);
    }

    @Test
    void theBudgetIsTheLesserOfCallTimeoutAndTimeLeftMinusMargin() {
        assertThat(AttemptBudget.attempt(CALL, Duration.ofSeconds(100), Duration.ofSeconds(10)))
                .contains(CALL);
        assertThat(AttemptBudget.attempt(CALL, Duration.ofSeconds(30), Duration.ofSeconds(10)))
                .contains(Duration.ofMillis(19_700));
    }

    @Test
    void underOneSecondLeftMeansDoNotStart() {
        assertThat(AttemptBudget.attempt(CALL, Duration.ofSeconds(10), Duration.ofMillis(8_800))).isEmpty();
        assertThat(AttemptBudget.attempt(CALL, Duration.ofSeconds(10), Duration.ofMillis(8_700)))
                .contains(Duration.ofSeconds(1));
        assertThat(AttemptBudget.attempt(CALL, Duration.ofSeconds(10), Duration.ofSeconds(11))).isEmpty();
        assertThat(AttemptBudget.timeLeft(Duration.ofSeconds(10), Duration.ofMillis(8_800))).isEmpty();
        assertThat(AttemptBudget.timeLeft(Duration.ofSeconds(10), Duration.ofSeconds(2)))
                .contains(Duration.ofMillis(7_700));
    }

    @Test
    void aWaitLongerThanTheTimeLeftMeansStop() {
        assertThat(AttemptBudget.waitFits(Duration.ofSeconds(10), null, Duration.ofSeconds(500))).isTrue();
        assertThat(AttemptBudget.waitFits(Duration.ofSeconds(10), Duration.ofSeconds(60), Duration.ofSeconds(10)))
                .isTrue();
        assertThat(AttemptBudget.waitFits(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofSeconds(35)))
                .isFalse();
        assertThat(AttemptBudget.waitFits(Duration.ofSeconds(10), Duration.ofSeconds(60), Duration.ofSeconds(59)))
                .isFalse();
    }

    @Test
    void aBudgetEqualToTheCallTimeoutIsAFullAttempt() {
        assertThat(AttemptBudget.fullAttempt(CALL, CALL)).isTrue();
        assertThat(AttemptBudget.fullAttempt(Duration.ofSeconds(59), CALL)).isFalse();
    }
}
