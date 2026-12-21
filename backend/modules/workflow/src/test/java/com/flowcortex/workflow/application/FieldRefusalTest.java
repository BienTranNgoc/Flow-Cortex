package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.application.FieldRefusal.Reason;
import org.junit.jupiter.api.Test;

class FieldRefusalTest {

    @Test
    void exposesFieldReasonAndSafeMessage() {
        for (Reason reason : Reason.values()) {
            FieldRefusal refusal = new FieldRefusal("fields[0].text", reason);
            assertThat(refusal.field()).isEqualTo("fields[0].text");
            assertThat(refusal.reason()).isEqualTo(reason);
            assertThat(refusal.getMessage()).isEqualTo("fields[0].text " + reason);
        }
    }
}
