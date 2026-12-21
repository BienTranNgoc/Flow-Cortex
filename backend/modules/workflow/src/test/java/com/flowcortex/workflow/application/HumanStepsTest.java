package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class HumanStepsTest {

    @Test
    void mapsHumanStepTypesAndRejectsOthers() {
        assertThat(HumanSteps.TYPES).containsExactlyInAnyOrder(HumanSteps.APPROVAL_CHECKPOINT, HumanSteps.QA_REVIEW);
        assertThat(HumanSteps.reviewType(HumanSteps.APPROVAL_CHECKPOINT)).isEqualTo("APPROVAL_CHECKPOINT");
        assertThat(HumanSteps.reviewType(HumanSteps.QA_REVIEW)).isEqualTo("QA_REVIEW");

        assertThatThrownBy(() -> HumanSteps.reviewType("echo"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Not a human step type");
    }
}
