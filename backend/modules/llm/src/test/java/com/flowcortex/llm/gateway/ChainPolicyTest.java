package com.flowcortex.llm.gateway;

import static com.flowcortex.llm.api.LlmJsonResult.Kind.QUOTA_EXCEEDED;
import static com.flowcortex.llm.api.LlmJsonResult.Kind.REJECTED;
import static com.flowcortex.llm.api.LlmJsonResult.Kind.TIMEOUT;
import static com.flowcortex.llm.api.LlmJsonResult.Kind.UNREACHABLE;
import static com.flowcortex.llm.api.LlmJsonResult.Kind.UNUSABLE;
import static com.flowcortex.llm.api.LlmJsonResult.Kind.UPSTREAM;
import static com.flowcortex.llm.gateway.ChainPolicy.Mode.CHAT;
import static com.flowcortex.llm.gateway.ChainPolicy.Mode.JSON;
import static com.flowcortex.llm.gateway.ChainPolicy.Mode.SPEECH;
import static com.flowcortex.llm.gateway.ChainPolicy.Verdict.NEXT_MODEL;
import static com.flowcortex.llm.gateway.ChainPolicy.Verdict.RETRY_AFTER_WAIT;
import static com.flowcortex.llm.gateway.ChainPolicy.Verdict.STOP;
import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.LlmJsonResult.Kind;
import org.junit.jupiter.api.Test;

class ChainPolicyTest {

    @Test
    void anAnswerOrABlockEndsTheCallInBothModes() {
        assertThat(ChainPolicy.next(JSON, 1, 3, null)).isEqualTo(STOP);
        assertThat(ChainPolicy.next(SPEECH, 1, 3, null)).isEqualTo(STOP);
    }

    @Test
    void anUnusableAnswerEndsTheCallInBothModes() {
        assertThat(ChainPolicy.next(JSON, 1, 3, UNUSABLE)).isEqualTo(STOP);
        assertThat(ChainPolicy.next(SPEECH, 1, 3, UNUSABLE)).isEqualTo(STOP);
    }

    @Test
    void quotaIsRetriedAfterAWaitInJsonModeAndMovesOnAtOnceInSpeechMode() {
        assertThat(ChainPolicy.next(JSON, 1, 3, QUOTA_EXCEEDED)).isEqualTo(RETRY_AFTER_WAIT);
        assertThat(ChainPolicy.next(JSON, 3, 3, QUOTA_EXCEEDED)).isEqualTo(NEXT_MODEL);
        assertThat(ChainPolicy.next(SPEECH, 1, 3, QUOTA_EXCEEDED)).isEqualTo(NEXT_MODEL);
    }

    @Test
    void aRejectedRequestMovesOnInJsonModeAndEndsTheCallInSpeechMode() {
        assertThat(ChainPolicy.next(JSON, 1, 3, REJECTED)).isEqualTo(NEXT_MODEL);
        assertThat(ChainPolicy.next(SPEECH, 1, 3, REJECTED)).isEqualTo(STOP);
    }

    @Test
    void outagesAreRetriedAfterAWaitInBothModes() {
        for (Kind kind : new Kind[] {UPSTREAM, TIMEOUT, UNREACHABLE}) {
            assertThat(ChainPolicy.next(JSON, 1, 3, kind)).isEqualTo(RETRY_AFTER_WAIT);
            assertThat(ChainPolicy.next(JSON, 2, 3, kind)).isEqualTo(RETRY_AFTER_WAIT);
            assertThat(ChainPolicy.next(SPEECH, 1, 3, kind)).isEqualTo(RETRY_AFTER_WAIT);
        }
    }

    @Test
    void aChatRetriesAnOutageAndMovesOnFromAQuotaOrARejectedRequest() {
        assertThat(ChainPolicy.next(CHAT, 1, 2, UPSTREAM)).isEqualTo(RETRY_AFTER_WAIT);
        assertThat(ChainPolicy.next(CHAT, 2, 2, UPSTREAM)).isEqualTo(NEXT_MODEL);
        assertThat(ChainPolicy.next(CHAT, 1, 2, QUOTA_EXCEEDED)).isEqualTo(NEXT_MODEL);
        assertThat(ChainPolicy.next(CHAT, 1, 2, REJECTED)).isEqualTo(NEXT_MODEL);
        assertThat(ChainPolicy.attemptsFor(CHAT, 1, 2)).isEqualTo(2);
    }

    @Test
    void aRejectedRequestIsAModelFaultOnlyForItsKeyOrAnUnknownModel() {
        assertThat(ChainPolicy.modelFault(REJECTED, 401)).isTrue();
        assertThat(ChainPolicy.modelFault(REJECTED, 403)).isTrue();
        assertThat(ChainPolicy.modelFault(REJECTED, 404)).isTrue();
        assertThat(ChainPolicy.modelFault(REJECTED, 400)).isFalse();
        assertThat(ChainPolicy.modelFault(UNUSABLE, 200)).isFalse();
        assertThat(ChainPolicy.modelFault(QUOTA_EXCEEDED, 429)).isTrue();
    }

    @Test
    void usedUpAttemptsMoveToTheNextModel() {
        assertThat(ChainPolicy.next(JSON, 3, 3, UPSTREAM)).isEqualTo(NEXT_MODEL);
        assertThat(ChainPolicy.next(SPEECH, 3, 3, TIMEOUT)).isEqualTo(NEXT_MODEL);
        assertThat(ChainPolicy.next(SPEECH, 1, 1, UPSTREAM)).isEqualTo(NEXT_MODEL);
        assertThat(ChainPolicy.next(JSON, 1, 1, UNREACHABLE)).isEqualTo(NEXT_MODEL);
    }

    @Test
    void laterVoiceModelsGetOneAttemptAndEveryJsonModelGetsAll() {
        assertThat(ChainPolicy.attemptsFor(SPEECH, 0, 3)).isEqualTo(3);
        assertThat(ChainPolicy.attemptsFor(SPEECH, 1, 3)).isEqualTo(1);
        assertThat(ChainPolicy.attemptsFor(JSON, 0, 3)).isEqualTo(3);
        assertThat(ChainPolicy.attemptsFor(JSON, 1, 3)).isEqualTo(3);
    }

    @Test
    void anUnusableAnswerStaysUnusableWhateverQuotaWasRemembered() {
        // Speech: T 429, then L 200 without audio.
        assertThat(ChainPolicy.finalKind(UNUSABLE, true)).isEqualTo(UNUSABLE);
        assertThat(ChainPolicy.finalKind(UNUSABLE, false)).isEqualTo(UNUSABLE);
    }

    @Test
    void aRememberedQuotaOutranksTheLastFailure() {
        // Speech: T 429, then L 400. JSON: A 429 throughout, B 503 throughout.
        assertThat(ChainPolicy.finalKind(REJECTED, true)).isEqualTo(QUOTA_EXCEEDED);
        assertThat(ChainPolicy.finalKind(UPSTREAM, true)).isEqualTo(QUOTA_EXCEEDED);
    }

    @Test
    void withoutQuotaTheLastFailureIsTheFinalKind() {
        assertThat(ChainPolicy.finalKind(REJECTED, false)).isEqualTo(REJECTED);
        assertThat(ChainPolicy.finalKind(UPSTREAM, false)).isEqualTo(UPSTREAM);
        assertThat(ChainPolicy.finalKind(TIMEOUT, false)).isEqualTo(TIMEOUT);
    }
}
