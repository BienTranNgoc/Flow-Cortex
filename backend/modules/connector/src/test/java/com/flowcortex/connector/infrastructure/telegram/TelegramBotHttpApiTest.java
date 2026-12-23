package com.flowcortex.connector.infrastructure.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.api.TelegramMedia;
import com.flowcortex.connector.application.telegram.TelegramBotApi.Reply;
import com.flowcortex.connector.application.telegram.TelegramProperties;
import com.flowcortex.connector.infrastructure.OutboundHttp;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;

class TelegramBotHttpApiTest {

    private final OutboundHttp http = mock(OutboundHttp.class);
    private final TelegramProperties properties = new TelegramProperties(true, URI.create("https://api.telegram.org/"),
            Duration.ofSeconds(8), Duration.ofSeconds(15));
    private final TelegramBotHttpApi api = new TelegramBotHttpApi(http, properties);

    @Test
    void getMeAndGetUpdatesBuildExpectedUrisAndParseJsonReplies() {
        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(200, "application/json",
                "{\"ok\":true,\"result\":{\"id\":42,\"username\":\"nodi_bot\"}}", false, null));

        Reply me = api.getMe("123:tok");
        assertThat(me.ok()).isTrue();
        assertThat(me.errorCode()).isZero();
        assertThat(me.tokenRejected()).isFalse();
        assertThat(me.result()).isInstanceOf(Map.class);

        api.getUpdates("123:tok");

        ArgumentCaptor<OutboundHttp.Request> captor = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(http, org.mockito.Mockito.times(2)).execute(eq("telegram"), captor.capture());
        assertThat(captor.getAllValues().get(0).uri()).hasToString("https://api.telegram.org/bot123:tok/getMe");
        assertThat(captor.getAllValues().get(0).readTimeout()).isEqualTo(Duration.ofSeconds(8));
        assertThat(captor.getAllValues().get(1).uri())
                .hasToString("https://api.telegram.org/bot123:tok/getUpdates?limit=100&timeout=0");
    }

    @Test
    void baseUrlWithoutTrailingSlashStillBuildsValidUri() {
        TelegramBotHttpApi noSlash = new TelegramBotHttpApi(http,
                new TelegramProperties(true, URI.create("https://tg.example"), null, null));
        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(200, "application/json",
                "{\"ok\":true}", false, null));

        noSlash.getMe("1:tok");

        ArgumentCaptor<OutboundHttp.Request> captor = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(http).execute(eq("telegram"), captor.capture());
        assertThat(captor.getValue().uri()).hasToString("https://tg.example/bot1:tok/getMe");
    }

    @Test
    void lookupThrowsUpstreamUnavailableOn5xxAndReturns4xxRefusals() {
        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(502, "text/html",
                "<html>bad gateway</html>", false, null));

        assertThatThrownBy(() -> api.getMe("1:tok"))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE));

        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(401, "application/json",
                "{\"ok\":false,\"error_code\":401,\"description\":\"Unauthorized\"}", false, null));
        Reply unauthorized = api.getMe("1:tok");
        assertThat(unauthorized.ok()).isFalse();
        assertThat(unauthorized.errorCode()).isEqualTo(401);
        assertThat(unauthorized.description()).isEqualTo("Unauthorized");
        assertThat(unauthorized.tokenRejected()).isTrue();

        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(404, "application/json",
                "{\"ok\":false,\"error_code\":404}", false, null));
        assertThat(api.getUpdates("1:tok").tokenRejected()).isTrue();
    }

    @Test
    void sendPostsJsonAndReturnsAllStatusesIncluding5xxAndRetryAfter() {
        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(429, "application/json",
                "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\",\"parameters\":{\"retry_after\":9}}",
                false, null));

        Reply limited = api.send("1:tok", "sendMessage", Map.of("chat_id", 10L, "text", "hi"));

        ArgumentCaptor<OutboundHttp.Request> captor = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(http).execute(eq("telegram"), captor.capture());
        assertThat(captor.getValue().method()).isEqualTo(HttpMethod.POST);
        assertThat(captor.getValue().readTimeout()).isEqualTo(Duration.ofSeconds(15));
        assertThat(new String(captor.getValue().body(), StandardCharsets.UTF_8)).contains("\"chat_id\":10");

        assertThat(limited.ok()).isFalse();
        assertThat(limited.errorCode()).isEqualTo(429);
        assertThat(limited.retryAfter()).isEqualTo(9);
        assertThat(limited.tokenRejected()).isFalse();

        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(503, "text/plain",
                "", false, null));
        Reply serverErr = api.send("1:tok", "sendMessage", Map.of());
        assertThat(serverErr.ok()).isFalse();
        assertThat(serverErr.errorCode()).isEqualTo(503);
    }

    @Test
    void uploadSendsTheFieldsAndTheFileAsOneMultipartBody() {
        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(200, "application/json",
                "{\"ok\":true,\"result\":{\"message_id\":5}}", false, null));

        Reply reply = api.upload("1:tok", "sendDocument", Map.of("caption", "Báo cáo"), "document",
                new TelegramMedia.Upload("a\"\r\nX: y.csv", "text/csv", "1,2".getBytes(StandardCharsets.UTF_8)));

        ArgumentCaptor<OutboundHttp.Request> captor = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(http).execute(eq("telegram"), captor.capture());
        String type = captor.getValue().headers().get("Content-Type");
        String boundary = type.substring(type.indexOf('=') + 1);
        assertThat(new String(captor.getValue().body(), StandardCharsets.UTF_8)).isEqualTo("--" + boundary
                + "\r\nContent-Disposition: form-data; name=\"caption\"\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n"
                + "Báo cáo\r\n--" + boundary
                + "\r\nContent-Disposition: form-data; name=\"document\"; filename=\"a___X: y.csv\"\r\n"
                + "Content-Type: text/csv\r\n\r\n1,2\r\n--" + boundary + "--\r\n");
        assertThat(captor.getValue().readTimeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(reply.ok()).isTrue();
    }

    @Test
    void nonJsonBlankAndPartialJsonResponsesFallbackCleanly() {
        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(200, "text/plain",
                null, false, null));
        assertThat(api.send("1:tok", "sendMessage", Map.of())).isEqualTo(new Reply(true, 0, null, null, null));

        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(199, "text/plain",
                "   ", false, null));
        assertThat(api.send("1:tok", "sendMessage", Map.of())).isEqualTo(new Reply(false, 199, null, null, null));

        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(300, "text/plain",
                "not-json", false, null));
        assertThat(api.send("1:tok", "sendMessage", Map.of())).isEqualTo(new Reply(false, 300, null, null, null));

        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(400, "application/json",
                "{\"ok\":false,\"description\":123,\"parameters\":{\"retry_after\":\"bad\"}}", false, null));
        Reply partial = api.send("1:tok", "sendMessage", Map.of());
        assertThat(partial.errorCode()).isEqualTo(400);
        assertThat(partial.description()).isNull();
        assertThat(partial.retryAfter()).isNull();

        when(http.execute(eq("telegram"), any())).thenReturn(new OutboundHttp.Response(400, "application/json",
                "{\"ok\":false,\"parameters\":\"not-a-map\"}", false, null));
        assertThat(api.send("1:tok", "sendMessage", Map.of()).retryAfter()).isNull();
    }
}
