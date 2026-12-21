package com.flowcortex.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmTextResult;
import com.flowcortex.llm.gemini.GeminiAttempts.Attempt;
import com.flowcortex.llm.gemini.GeminiAttempts.Interpreted;
import com.flowcortex.llm.gemini.GeminiAttempts.InterpretedText;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GeminiAttemptsTest {

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void statusKindAndOutcomeCoverAllCategories() {
        assertThat(GeminiAttempts.statusKind(200)).isNull();
        assertThat(GeminiAttempts.statusKind(299)).isNull();
        assertThat(GeminiAttempts.statusKind(199)).isEqualTo(Kind.UPSTREAM);
        assertThat(GeminiAttempts.statusKind(302)).isEqualTo(Kind.UPSTREAM);
        assertThat(GeminiAttempts.statusKind(429)).isEqualTo(Kind.QUOTA_EXCEEDED);
        assertThat(GeminiAttempts.statusKind(400)).isEqualTo(Kind.REJECTED);
        assertThat(GeminiAttempts.statusKind(404)).isEqualTo(Kind.REJECTED);
        assertThat(GeminiAttempts.statusKind(500)).isEqualTo(Kind.UPSTREAM);

        assertThat(GeminiAttempts.outcome(Kind.REJECTED)).isEqualTo("config_error");
        assertThat(GeminiAttempts.outcome(Kind.TIMEOUT)).isEqualTo("timeout");
        assertThat(GeminiAttempts.outcome(Kind.UNREACHABLE)).isEqualTo("unreachable");
    }

    @Test
    void ioKindClassifiesNetworkTimeoutAndDeepCauseChains() {
        assertIoKind(new HttpConnectTimeoutException("connect"), Kind.UNREACHABLE);
        assertIoKind(new ConnectException("refused"), Kind.UNREACHABLE);
        assertIoKind(new UnknownHostException("dns"), Kind.UNREACHABLE);
        assertIoKind(new NoRouteToHostException("route"), Kind.UNREACHABLE);
        assertIoKind(new SocketTimeoutException("read"), Kind.TIMEOUT);
        assertIoKind(new HttpTimeoutException("http"), Kind.TIMEOUT);
        assertIoKind(new IOException("other"), Kind.UPSTREAM);

        IOException deep = new IOException("1", new IOException("2", new IOException("3",
                new IOException("4", new IOException("5", new SocketTimeoutException("too deep"))))));
        assertIoKind(deep, Kind.UPSTREAM);
    }

    private static void assertIoKind(IOException exception, Kind expected) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://llm.test/models")).andExpect(method(HttpMethod.GET))
                .andRespond(withException(exception));

        Attempt attempt = GeminiAttempts.get(builder.build(), "key", "https://llm.test/models");

        assertThat(attempt.ok()).isFalse();
        assertThat(attempt.kind()).isEqualTo(expected);
        server.verify();
    }

    @Test
    void sendAndGetHandleSuccessAndErrorStatuses() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://llm.test/ok")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://llm.test/err")).andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST));

        RestClient client = builder.build();
        Attempt ok = GeminiAttempts.send(client, "key", utf8("{}"), "https://llm.test/ok");
        Attempt bad = GeminiAttempts.get(client, "key", "https://llm.test/err");

        assertThat(ok.ok()).isTrue();
        assertThat(bad.ok()).isFalse();
        assertThat(bad.kind()).isEqualTo(Kind.REJECTED);
        server.verify();
    }

    @Test
    void interpretJsonAndSlotJsonCoverNullMalformedBlocksThoughtsAndVersions() {
        assertThat(GeminiAttempts.interpretJson("m", null).result()).isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));
        assertThat(GeminiAttempts.interpretJson("m", utf8("{bad")).result())
                .isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));

        Interpreted promptBlocked = GeminiAttempts.interpretJson("m",
                utf8("{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}"));
        assertThat(promptBlocked.result()).isEqualTo(new LlmJsonResult.Blocked("SAFETY"));

        Interpreted finishBlocked = GeminiAttempts.interpretJson("m",
                utf8("{\"candidates\":[{\"finishReason\":\"BLOCKLIST\"}]}"));
        assertThat(finishBlocked.result()).isEqualTo(new LlmJsonResult.Blocked("BLOCKLIST"));

        Interpreted nonJsonHandBack = GeminiAttempts.interpretSlotJson("m",
                utf8("{\"candidates\":[{\"content\":{\"parts\":[{\"thought\":true,\"text\":\"skip\"},"
                        + "{\"inlineData\":{}},{\"text\":\"not json\"}]},\"finishReason\":\"STOP\"}]}"));
        assertThat(nonJsonHandBack.unparsed()).isNotNull();
        assertThat(nonJsonHandBack.unparsed().text()).isEqualTo("not json");
        assertThat(nonJsonHandBack.unparsed().endedNormally()).isTrue();

        Interpreted nonJsonNoHandBack = GeminiAttempts.interpretJson("m",
                utf8("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"not json\"}]}}]}"));
        assertThat(nonJsonNoHandBack.unparsed()).isNull();
        assertThat(nonJsonNoHandBack.result()).isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));

        Interpreted truncatedJson = GeminiAttempts.interpretJson("m",
                utf8("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{}\"}]},\"finishReason\":\"MAX_TOKENS\"}]}"));
        assertThat(truncatedJson.result()).isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));

        Interpreted answeredNullFinish = GeminiAttempts.interpretJson("m",
                utf8("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"a\\\":1}\"}]}}],\"modelVersion\":\"   \"}"));
        assertThat(answeredNullFinish.result()).isEqualTo(new LlmJsonResult.Answered("{\"a\":1}", "m", 0, 0));

        Interpreted answeredWithVersion = GeminiAttempts.interpretJson("m",
                utf8("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{}\"}]},\"finishReason\":\"STOP\"}],"
                        + "\"modelVersion\":\"m-001\",\"usageMetadata\":{\"promptTokenCount\":3,\"candidatesTokenCount\":4}}"));
        assertThat(answeredWithVersion.result()).isEqualTo(new LlmJsonResult.Answered("{}", "m-001", 3, 4));
    }

    @Test
    void interpretTextCoversNullMalformedBlocksTruncationAndVersions() {
        assertThat(GeminiAttempts.interpretText("m", null).result()).isEqualTo(new LlmTextResult.Failed(Kind.UNUSABLE));
        assertThat(GeminiAttempts.interpretText("m", utf8("{bad")).result())
                .isEqualTo(new LlmTextResult.Failed(Kind.UNUSABLE));

        InterpretedText promptBlocked = GeminiAttempts.interpretText("m",
                utf8("{\"promptFeedback\":{\"blockReason\":\"PROHIBITED_CONTENT\"}}"));
        assertThat(promptBlocked.result()).isEqualTo(new LlmTextResult.Blocked("PROHIBITED_CONTENT"));

        InterpretedText finishBlocked = GeminiAttempts.interpretText("m",
                utf8("{\"candidates\":[{\"finishReason\":\"SPII\"}]}"));
        assertThat(finishBlocked.result()).isEqualTo(new LlmTextResult.Blocked("SPII"));

        InterpretedText truncated = GeminiAttempts.interpretText("m",
                utf8("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hi\"}]},\"finishReason\":\"MAX_TOKENS\"}]}"));
        assertThat(truncated.result()).isEqualTo(new LlmTextResult.Failed(Kind.UNUSABLE));

        InterpretedText noText = GeminiAttempts.interpretText("m",
                utf8("{\"candidates\":[{\"content\":{\"parts\":[{\"thought\":true,\"text\":\"hmm\"}]},\"finishReason\":\"STOP\"}]}"));
        assertThat(noText.result()).isEqualTo(new LlmTextResult.Failed(Kind.UNUSABLE));

        InterpretedText okDefaultModel = GeminiAttempts.interpretText("m",
                utf8("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hello\"}]}}]}"));
        assertThat(okDefaultModel.result()).isEqualTo(new LlmTextResult.Answered("hello", "m", 0, 0));

        InterpretedText okVersioned = GeminiAttempts.interpretText("m",
                utf8("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hello\"}]},\"finishReason\":\"STOP\"}],"
                        + "\"modelVersion\":\"m-002\"}"));
        assertThat(okVersioned.result()).isEqualTo(new LlmTextResult.Answered("hello", "m-002", 0, 0));
    }
}
