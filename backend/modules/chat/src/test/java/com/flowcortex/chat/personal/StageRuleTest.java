package com.flowcortex.chat.personal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class StageRuleTest {

    private static final Read<Optional<Instant>> COMPLETED = Read.of(Optional.of(Instant.parse("2026-11-01T00:00:00Z")));
    private static final Read<Optional<Instant>> NOT_COMPLETED = Read.of(Optional.empty());

    @Test
    void aCompletedRunWinsWhateverOnboardingSays() {
        assertThat(StageRule.classify(Read.of(true), NOT_COMPLETED)).isEqualTo(Stage.RETURNING);
        assertThat(StageRule.classify(Read.of(true), COMPLETED)).isEqualTo(Stage.RETURNING);
        assertThat(StageRule.classify(Read.of(true), Read.unreadable())).isEqualTo(Stage.RETURNING);
    }

    @Test
    void anOnboardedMemberWithoutARunIsActivating() {
        assertThat(StageRule.classify(Read.of(false), COMPLETED)).isEqualTo(Stage.ACTIVATING);
    }

    @Test
    void noRunAndNoCompletedOnboardingIsNew() {
        assertThat(StageRule.classify(Read.of(false), NOT_COMPLETED)).isEqualTo(Stage.NEW);
    }

    @Test
    void anUnreadableInputThatDecidesTheStageGivesNeutral() {
        assertThat(StageRule.classify(Read.unreadable(), COMPLETED)).isEqualTo(Stage.NEUTRAL);
        assertThat(StageRule.classify(Read.unreadable(), NOT_COMPLETED)).isEqualTo(Stage.NEUTRAL);
        assertThat(StageRule.classify(Read.unreadable(), Read.unreadable())).isEqualTo(Stage.NEUTRAL);
        assertThat(StageRule.classify(Read.of(false), Read.unreadable())).isEqualTo(Stage.NEUTRAL);
    }
}
