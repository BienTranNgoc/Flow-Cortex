package com.flowcortex.llm.gateway;

import static com.flowcortex.llm.gateway.GatewayFixture.ARK_KEY;
import static com.flowcortex.llm.gateway.GatewayFixture.FLASH;
import static com.flowcortex.llm.gateway.GatewayFixture.KEY;
import static com.flowcortex.llm.gateway.GatewayFixture.LITE;
import static com.flowcortex.llm.gateway.GatewayFixture.SCHEMA;
import static com.flowcortex.llm.gateway.GatewayFixture.SEED;
import static com.flowcortex.llm.gateway.GatewayFixture.arkAnswer;
import static com.flowcortex.llm.gateway.GatewayFixture.geminiAnswer;
import static com.flowcortex.llm.gateway.GatewayFixture.slot;
import static com.flowcortex.llm.gateway.GatewayFixture.slots;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.cooldown.CooldownGate;
import com.flowcortex.llm.gateway.GatewayFixture.StubServer;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** Answers that are not strict JSON: repaired locally, asked again on a slot that says so, or unusable. */
class SlotGatewayRepairTest {

    private static final Duration CALL = Duration.ofSeconds(60);

    private static final String UNREADABLE = "Here you go, I think it is fine";

    private final GatewayFixture fx = new GatewayFixture();

    private final CooldownGate gate = mock(CooldownGate.class);

    private SlotGateway gateway(boolean reask, String... models) {
        return fx.stubbed(slots(Map.of("s", slot(1, CALL, reask, models))), KEY, ARK_KEY, gate, null);
    }

    private static LlmSlotRequest request(Duration deadline) {
        return new LlmSlotRequest("s", null, "translate these", SCHEMA, null, deadline, null);
    }

    @Test
    void aFencedGeminiAnswerIsRepaired() {
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer("```json\n[\"x\"]\n```", "STOP", 4, 2),
                MediaType.APPLICATION_JSON));

        LlmJsonResult result = gateway(false, LITE).generateJson(request(null));

        assertThat(result).isEqualTo(new LlmJsonResult.Answered("[\"x\"]", LITE, 4, 2));
        assertThat(fx.meters.get("llm.json.repaired").tag("tier", "fence").counter().count()).isEqualTo(1);
    }

    @Test
    void aFencedArkAnswerIsRepairedToo() {
        fx.expectArk().andRespond(withSuccess(arkAnswer("```\n[\"x\"]\n```"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = gateway(false, SEED).generateJson(request(null));

        assertThat(result).isEqualTo(new LlmJsonResult.Answered("[\"x\"]", SEED, 0, 0));
        assertThat(fx.meters.get("llm.json.repaired").tag("tier", "fence").counter().count()).isEqualTo(1);
    }

    @Test
    void aTruncatedAnswerStaysUnusable() {
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer("[\"x", "MAX_TOKENS", 0, 0),
                MediaType.APPLICATION_JSON));

        assertThat(gateway(true, LITE, FLASH).generateJson(request(null)))
                .isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));
        assertThat(fx.meters.find("llm.json.repaired").counter()).isNull();
        fx.gemini.verify();
    }

    @Test
    void anUnparseableAnswerWithoutReaskEndsUnusableAfterOneRequest() {
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer(UNREADABLE), MediaType.APPLICATION_JSON));

        assertThat(gateway(false, LITE, FLASH).generateJson(request(null)))
                .isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));
        assertThat(fx.waits).isEmpty();
        fx.gemini.verify();
    }

    @Test
    void reaskFixesTheAnswerWithTokensSummed() {
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer(UNREADABLE, "STOP", 10, 5),
                MediaType.APPLICATION_JSON));
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer("[\"ok\"]", "STOP", 7, 3),
                MediaType.APPLICATION_JSON));

        LlmJsonResult result = gateway(true, LITE).generateJson(request(null));

        assertThat(result).isEqualTo(new LlmJsonResult.Answered("[\"ok\"]", LITE, 17, 8));
        verify(gate, never()).recordFailure(anyString(), any(), anyString());
        fx.gemini.verify();
    }

    @Test
    void aReaskStillUnparseableEndsUnusableAndTheFallbackGetsNothing() {
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer(UNREADABLE), MediaType.APPLICATION_JSON));
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer("still prose"), MediaType.APPLICATION_JSON));

        assertThat(gateway(true, LITE, FLASH).generateJson(request(null)))
                .isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));
        fx.gemini.verify();
    }

    @Test
    void aReaskTransportFailureEndsUnusableAndRecordsNoCooldown() {
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer(UNREADABLE), MediaType.APPLICATION_JSON));
        fx.expectGemini(LITE).andRespond(withServerError());

        assertThat(gateway(true, LITE, FLASH).generateJson(request(null)))
                .isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));
        verify(gate, never()).recordFailure(anyString(), any(), anyString());
        fx.gemini.verify();
    }

    @Test
    void aReaskWithUnderOneSecondLeftIsNotSentAndEndsTimeout() {
        fx.expectGemini(LITE).andRespond(r -> {
            try {
                Thread.sleep(900);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return withSuccess(geminiAnswer(UNREADABLE), MediaType.APPLICATION_JSON).createResponse(r);
        });

        assertThat(gateway(true, LITE).generateJson(request(Duration.ofSeconds(2))))
                .isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
        fx.gemini.verify();
    }

    @Test
    void aReaskIsCutToTheTimeLeft() throws IOException {
        try (StubServer server = new StubServer(geminiAnswer(UNREADABLE))) {
            SlotGateway gateway = fx.overHttp(slots(Map.of("s", slot(1, CALL, true, LITE))), server.base(),
                    Duration.ofSeconds(30), gate, null);
            long started = System.nanoTime();

            LlmJsonResult result = gateway.generateJson(request(Duration.ofMillis(2_000)));
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

            assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
            assertThat(server.requests.get()).isEqualTo(2);
            assertThat(elapsed).isBetween(Duration.ofMillis(1_300), Duration.ofMillis(1_950));
        }
    }

    @Test
    void theReaskPromptHoldsTheOriginalTheProblemAndThePreviousAnswer() {
        fx.expectGemini(LITE).andRespond(withSuccess(geminiAnswer(UNREADABLE), MediaType.APPLICATION_JSON));
        fx.expectGemini(LITE).andExpect(jsonPath("$.contents[0].parts[0].text", Matchers.allOf(
                        Matchers.containsString("translate these"),
                        Matchers.containsString("could not be read as JSON"),
                        Matchers.containsString(UNREADABLE))))
                .andExpect(jsonPath("$.generationConfig.responseSchema.type").value("ARRAY"))
                .andRespond(withSuccess(geminiAnswer("[]"), MediaType.APPLICATION_JSON));

        assertThat(gateway(true, LITE).generateJson(request(null))).isInstanceOf(LlmJsonResult.Answered.class);
        fx.gemini.verify();
    }
}
