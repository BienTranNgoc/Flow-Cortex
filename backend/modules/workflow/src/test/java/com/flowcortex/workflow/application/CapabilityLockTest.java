package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.application.CapabilityLock.Kind;
import org.junit.jupiter.api.Test;

/** {@link CapabilityLock#violation}: a stored step keeps its type, and an iterate step its child type. */
class CapabilityLockTest {

    private static final String TRANSLATE = "{\"child\":{\"type\":\"translate\"}}";
    private static final String TTS = "{\"child\":{\"type\":\"tts\"}}";

    @Test
    void anAbsentTypeIsNotALockViolation() {
        assertThat(CapabilityLock.violation("echo", null, null, null)).isNull();
    }

    @Test
    void theStoredTypeSentAgainIsNotALockViolation() {
        assertThat(CapabilityLock.violation("echo", "echo", null, "{\"text\":\"a\"}")).isNull();
    }

    @Test
    void anotherTypeIsALockViolation() {
        assertThat(CapabilityLock.violation("echo", "fail", null, null)).isEqualTo(Kind.TYPE);
    }

    @Test
    void anotherTypeWinsOverAChildChange() {
        assertThat(CapabilityLock.violation("iterate", "echo", TRANSLATE, TTS)).isEqualTo(Kind.TYPE);
    }

    @Test
    void theSameIterateChildIsNotALockViolation() {
        assertThat(CapabilityLock.violation("iterate", "iterate", TRANSLATE,
                "{\"child\":{\"type\":\"translate\"},\"concurrency\":5}")).isNull();
    }

    @Test
    void anotherIterateChildIsALockViolation() {
        assertThat(CapabilityLock.violation("iterate", null, TRANSLATE, TTS)).isEqualTo(Kind.CHILD);
    }

    @Test
    void anUnchangedIterateConfigIsNotALockViolation() {
        assertThat(CapabilityLock.violation("iterate", null, TRANSLATE, null)).isNull();
    }

    @Test
    void aSentIterateConfigWithoutATextChildTypeIsLeftToTheIterateRule() {
        assertThat(CapabilityLock.violation("iterate", null, TRANSLATE, "{\"maxItems\":5}")).isNull();
        assertThat(CapabilityLock.violation("iterate", null, TRANSLATE, "{\"child\":{\"type\":7}}")).isNull();
        assertThat(CapabilityLock.violation("iterate", null, TRANSLATE, "not json")).isNull();
    }

    @Test
    void aStoredIterateConfigWithoutATextChildTypeLocksNothing() {
        assertThat(CapabilityLock.violation("iterate", null, "{\"maxItems\":5}", TTS)).isNull();
    }

    @Test
    void aChildTypeInAConfigOfAnotherTypeIsNotLocked() {
        assertThat(CapabilityLock.violation("echo", "echo", TRANSLATE, TTS)).isNull();
    }

    @Test
    void theChildTypeIsReadFromTheConfig() {
        assertThat(CapabilityLock.childType(TTS)).isEqualTo("tts");
        assertThat(CapabilityLock.childType("{\"maxItems\":5}")).isNull();
        assertThat(CapabilityLock.childType(null)).isNull();
    }
}
