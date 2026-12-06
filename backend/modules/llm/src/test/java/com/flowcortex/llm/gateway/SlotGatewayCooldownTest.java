package com.flowcortex.llm.gateway;

import static com.flowcortex.llm.gateway.GatewayFixture.ARK_KEY;
import static com.flowcortex.llm.gateway.GatewayFixture.FLASH;
import static com.flowcortex.llm.gateway.GatewayFixture.KEY;
import static com.flowcortex.llm.gateway.GatewayFixture.LITE;
import static com.flowcortex.llm.gateway.GatewayFixture.SCHEMA;
import static com.flowcortex.llm.gateway.GatewayFixture.SEED;
import static com.flowcortex.llm.gateway.GatewayFixture.TTS;
import static com.flowcortex.llm.gateway.GatewayFixture.arkAnswer;
import static com.flowcortex.llm.gateway.GatewayFixture.geminiAnswer;
import static com.flowcortex.llm.gateway.GatewayFixture.slot;
import static com.flowcortex.llm.gateway.GatewayFixture.slots;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.cooldown.CooldownGate;
import com.flowcortex.llm.gateway.GatewayFixture.StubServer;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** What the gateway asks of the shared cooldown and what it tells it. */
class SlotGatewayCooldownTest {

    private static final Duration CALL = Duration.ofSeconds(60);

    private final GatewayFixture fx = new GatewayFixture();

    private final CooldownGate gate = mock(CooldownGate.class);

    private static LlmSlotRequest request(String slot, Duration deadline) {
        return new LlmSlotRequest(slot, null, "translate these", SCHEMA, null, deadline, null);
    }

    private SlotGateway gateway() {
        return fx.stubbed(slots(Map.of(
                "two", slot(1, CALL, false, LITE, FLASH),
                "one", slot(1, CALL, false, LITE),
                "ark", slot(1, CALL, false, SEED),
                "voice", slot(1, CALL, false, TTS))), KEY, ARK_KEY, gate, null);
    }

    @Test
    void aCoolingFirstModelIsSkippedAndCounted() {
        when(gate.coolingAmong(any())).thenReturn(Set.of(LITE));
        fx.expectGemini(FLASH).andRespond(withSuccess(geminiAnswer("[]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = gateway().generateJson(request("two", null));

        assertThat(result).isInstanceOfSatisfying(LlmJsonResult.Answered.class,
                answered -> assertThat(answered.model()).isEqualTo(FLASH));
        assertThat(fx.meters.get("llm.cooldown.skipped").tag("slot", "two").tag("model", LITE).counter().count())
                .isEqualTo(1);
        fx.gemini.verify();
    }

    @Test
    void theLastModelIsTriedEvenWhenCooling() {
        when(gate.coolingAmong(any())).thenReturn(Set.of(LITE, FLASH));
        fx.expectGemini(FLASH).andRespond(withSuccess(geminiAnswer("[]"), MediaType.APPLICATION_JSON));

        assertThat(gateway().generateJson(request("two", null))).isInstanceOf(LlmJsonResult.Answered.class);

        assertThat(fx.meters.find("llm.cooldown.skipped").tag("model", FLASH).counter()).isNull();
        fx.gemini.verify();
    }

    @Test
    void theCoolingSetIsReadOncePerCall() {
        when(gate.coolingAmong(any())).thenReturn(Set.of());
        fx.expectGemini(LITE).andRespond(withServerError());
        fx.expectGemini(FLASH).andRespond(withServerError());

        gateway().generateJson(request("two", null));

        verify(gate, times(1)).coolingAmong(any());
    }

    @Test
    void modelFaultsAreRecordedAndAnswersBlocksAndUnusableAreNot() {
        SlotGateway gateway = gateway();
        fx.expectGemini(LITE).andRespond(withServerError());
        fx.expectGemini(LITE).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        fx.expectGemini(LITE).andRespond(withException(new SocketTimeoutException("timed out")));
        fx.expectGemini(LITE).andRespond(withException(new ConnectException("refused")));
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer("[]"), MediaType.APPLICATION_JSON));
        fx.expectGemini(LITE).andRespond(withSuccess(
                "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}", MediaType.APPLICATION_JSON));
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer("[\"x", "MAX_TOKENS", 0, 0),
                MediaType.APPLICATION_JSON));
        for (int i = 0; i < 7; i++) {
            gateway.generateJson(request("one", null));
        }

        verify(gate).recordFailure(LITE, ModelVendor.GEMINI, "upstream");
        verify(gate).recordFailure(LITE, ModelVendor.GEMINI, "quota_exceeded");
        verify(gate).recordFailure(LITE, ModelVendor.GEMINI, "timeout");
        verify(gate).recordFailure(LITE, ModelVendor.GEMINI, "unreachable");
        verify(gate, times(4)).recordFailure(anyString(), any(), anyString());
    }

    @Test
    void onlyA401403Or404RejectionIsRecorded() {
        SlotGateway gateway = gateway();
        HttpStatus[] notTheModel = {HttpStatus.BAD_REQUEST, HttpStatus.valueOf(413), HttpStatus.valueOf(422)};
        HttpStatus[] theModel = {HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND};
        for (HttpStatus status : notTheModel) {
            fx.expectGemini(LITE).andRespond(withStatus(status));
        }
        for (HttpStatus status : theModel) {
            fx.expectGemini(LITE).andRespond(withStatus(status));
        }
        fx.ark.expect(requestTo(GatewayFixture.ARK_BASE + "/chat/completions")).andRespond(
                withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"code\":\"ModelNotOpen\"}}"));

        for (int i = 0; i < notTheModel.length; i++) {
            gateway.generateJson(request("one", null));
        }
        verify(gate, never()).recordFailure(anyString(), any(), anyString());

        for (int i = 0; i < theModel.length; i++) {
            gateway.generateJson(request("one", null));
        }
        verify(gate, times(3)).recordFailure(LITE, ModelVendor.GEMINI, "rejected");

        gateway.generateJson(request("ark", null));
        verify(gate).recordFailure(SEED, ModelVendor.ARK, "rejected");
    }

    @Test
    void aDeadlineRefusalAndAnInterruptRecordNothing() {
        fx.expectGemini(LITE).andRespond(r -> {
            try {
                Thread.sleep(900);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return withServerError().createResponse(r);
        });
        fx.expectGemini(LITE).andRespond(request -> {
            Thread.currentThread().interrupt();
            throw new IOException("Request was interrupted");
        });

        LlmJsonResult result = gateway().generateJson(request("two", Duration.ofSeconds(2)));

        assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
        verify(gate, times(1)).recordFailure(LITE, ModelVendor.GEMINI, "upstream");
        verify(gate, never()).recordFailure(eq(FLASH), any(), anyString());

        try {
            assertThatThrownBy(() -> gateway().generateJson(request("one", null)))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            Thread.interrupted();
        }
        verify(gate, times(1)).recordFailure(anyString(), any(), anyString());
    }

    @Test
    void aCutShorterThanTheCallTimeoutRecordsNoCooldown() throws IOException {
        try (StubServer stalling = new StubServer()) {
            SlotGateway gateway = fx.overHttp(slots(Map.of("one", slot(1, CALL, false, LITE))), stalling.base(),
                    Duration.ofSeconds(30), gate, null);

            assertThat(gateway.generateJson(request("one", Duration.ofMillis(1_500))))
                    .isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
        }

        verify(gate, never()).recordFailure(anyString(), any(), anyString());
    }

    @Test
    void aCutEqualToTheCallTimeoutRecordsATimeout() throws IOException {
        try (StubServer stalling = new StubServer()) {
            SlotGateway gateway = fx.overHttp(slots(Map.of("one", slot(1, Duration.ofMillis(1_200), false, LITE))),
                    stalling.base(), Duration.ofSeconds(30), gate, null);

            assertThat(gateway.generateJson(request("one", Duration.ofSeconds(10))))
                    .isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
        }

        verify(gate).recordFailure(LITE, ModelVendor.GEMINI, "timeout");
    }

    @Test
    void speechCallsNeitherReadNorRecord() {
        fx.gemini.expect(requestTo(GatewayFixture.GEMINI_BASE + "/interactions")).andRespond(withServerError());

        gateway().speak("voice", "Xin chào", "Kore");

        verifyNoInteractions(gate);
    }

    @Test
    void anArkModelWithAnAnswerRecordsNothing() {
        fx.expectArk().andRespond(withSuccess(arkAnswer("[]"), MediaType.APPLICATION_JSON));

        gateway().generateJson(request("ark", null));

        verify(gate, never()).recordFailure(anyString(), any(), anyString());
    }
}
