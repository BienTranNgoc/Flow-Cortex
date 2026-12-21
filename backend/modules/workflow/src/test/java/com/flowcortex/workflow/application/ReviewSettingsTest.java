package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class ReviewSettingsTest {

    @Test
    void storesPositiveExpiryAndAiQuestionsFlag() {
        ReviewSettings on = new ReviewSettings(Duration.ofDays(7), true);
        assertThat(on.expireAfter()).isEqualTo(Duration.ofDays(7));
        assertThat(on.aiQuestionsEnabled()).isTrue();

        ReviewSettings off = new ReviewSettings(Duration.ofMinutes(1), false);
        assertThat(off.expireAfter()).isEqualTo(Duration.ofMinutes(1));
        assertThat(off.aiQuestionsEnabled()).isFalse();
    }

    @Test
    void rejectsZeroOrNegativeExpiry() {
        assertThatThrownBy(() -> new ReviewSettings(Duration.ZERO, false))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ReviewSettings(Duration.ofSeconds(-5), true))
                .isInstanceOf(IllegalStateException.class);
    }
}
