package com.flowcortex.connector.infrastructure.slack;

import com.flowcortex.connector.application.slack.SlackProperties;
import com.flowcortex.connector.application.slack.SlackWebhookApi;
import com.flowcortex.connector.infrastructure.OutboundHttp;
import java.net.URI;
import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@link SlackWebhookApi} over {@link OutboundHttp}. The webhook address is the secret, so it is never logged. */
@Component
class SlackWebhookHttpApi implements SlackWebhookApi {

    private static final String CONNECTOR = "slack";

    private final OutboundHttp http;
    private final SlackProperties properties;
    private final JsonMapper json = JsonMapper.builder().build();

    SlackWebhookHttpApi(OutboundHttp http, SlackProperties properties) {
        this.http = http;
        this.properties = properties;
    }

    @Override
    public Reply post(URI webhook, Map<String, Object> payload) {
        OutboundHttp.Response response = http.execute(CONNECTOR, new OutboundHttp.Request(HttpMethod.POST, webhook,
                Map.of("Content-Type", "application/json"), json.writeValueAsBytes(payload),
                properties.sendTimeout()));
        return new Reply(response.status(), response.retryAfter());
    }
}
