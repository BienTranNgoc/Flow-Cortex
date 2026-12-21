package com.flowcortex.connector.application.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.api.ConnectorConnection;
import com.flowcortex.connector.api.ConnectorCredentials;
import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.api.ConnectorTokens;
import com.flowcortex.connector.api.HttpConnectorRequest;
import com.flowcortex.connector.api.HttpConnectorResponse;
import com.flowcortex.connector.application.ConnectorAccess;
import com.flowcortex.connector.application.ConnectorAccess.Granted;
import com.flowcortex.connector.application.http.HttpConnectorService.SaveCommand;
import com.flowcortex.connector.application.http.HttpConnectorService.Saved;
import com.flowcortex.connector.application.http.HttpConnectorService.Summary;
import com.flowcortex.connector.infrastructure.OutboundHttp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;

class HttpConnectorServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");
    private static final String BASE = "https://api.example.com/v1";

    private final ConnectorAccess access = mock(ConnectorAccess.class);
    private final ConnectorCredentials credentials = mock(ConnectorCredentials.class);
    private final OutboundHttp outbound = mock(OutboundHttp.class);
    private final HttpConnectorService service = new HttpConnectorService(access, credentials, outbound);
    private final UUID member = UUID.randomUUID();

    private ConnectorConnection connection(String provider, Map<String, Object> metadata) {
        return new ConnectorConnection(provider, List.of(), metadata, null, true, true, null, NOW, NOW);
    }

    private Granted granted(String provider, Map<String, Object> metadata, String token, Map<String, String> extras) {
        return new Granted(connection(provider, metadata),
                new ConnectorTokens(HttpSecret.encode(token, extras), null, null, List.of()));
    }

    @Test
    void saveStoresNewAndExistingHttpConnectorAndRedactsCommandToString() {
        when(credentials.find(member, "notion")).thenReturn(Optional.empty());
        SaveCommand command = new SaveCommand("  Notion ", " My Notion ", "bearer", " sec_1 ", BASE + "/",
                null, null, Map.of("Notion-Version", "2022-06-28"));

        Saved saved = service.save(member, command);

        verify(access).requireMember(member, true);
        verify(credentials).connect(eq(member), eq("notion"), any(ConnectorTokens.class), any());
        assertThat(saved).isEqualTo(new Saved("notion", "My Notion", "bearer", BASE));
        assertThat(command.toString()).isEqualTo("SaveCommand[key=  Notion ]");

        when(credentials.find(member, "notion")).thenReturn(Optional.of(connection("notion", Map.of("kind", "http"))));
        assertThat(service.save(member, command).key()).isEqualTo("notion");
    }

    @Test
    void saveRejectsInvalidKeyOrCollisionWithNonHttpConnection() {
        SaveCommand badKey = new SaveCommand("google", "G", "bearer", "t", BASE, null, null, null);
        assertThatThrownBy(() -> service.save(member, badKey))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.detail().code()).isEqualTo("connector.http.keyInvalid"));

        when(credentials.find(member, "custom"))
                .thenReturn(Optional.of(connection("custom", Map.of("kind", "other"))));
        SaveCommand collision = new SaveCommand("custom", "C", "bearer", "t", BASE, null, null, null);
        assertThatThrownBy(() -> service.save(member, collision))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.detail().code()).isEqualTo("connector.http.keyInvalid"));
    }

    @Test
    void listFiltersHttpConnectionsAndSortsByKey() {
        Map<String, Object> m1 = new LinkedHashMap<>();
        m1.put("kind", "http");
        m1.put("label", "Zeta");
        m1.put("authType", "header");
        m1.put("baseUrl", BASE);
        m1.put("headerName", "X-Key");
        m1.put("extraHeaderNames", List.of("X-A", 123));

        Map<String, Object> m2 = new LinkedHashMap<>();
        m2.put("kind", "http");
        m2.put("authType", "query");
        m2.put("baseUrl", BASE);
        m2.put("paramName", "api_key");

        when(credentials.list(member, false)).thenReturn(List.of(
                connection("google", Map.of("email", "a@b.com")),
                connection("zeta", m1),
                connection("alpha", m2)));

        List<Summary> summaries = service.list(member);

        assertThat(summaries).containsExactly(
                new Summary("alpha", "alpha", "query", BASE, null, "api_key", List.of()),
                new Summary("zeta", "Zeta", "header", BASE, "X-Key", null, List.of("X-A")));
    }

    @Test
    void callExecutesPreparedRequestAndMapsStatusAndTruncation() {
        Map<String, Object> bearerMeta = Map.of("kind", "http", "authType", "bearer", "baseUrl", BASE);
        when(access.use(member, "crm", true)).thenReturn(granted("crm", bearerMeta, "tok", Map.of("X-Env", "prod")));
        when(outbound.execute(eq("crm"), any()))
                .thenReturn(new OutboundHttp.Response(200, "application/json", "{\"id\":1}", false, null));

        HttpConnectorRequest request = new HttpConnectorRequest("CRM", "POST", BASE + "/leads",
                Map.of("X-Req", "1"), Map.of("name", "A"));
        HttpConnectorResponse response = service.call(member, request);

        ArgumentCaptor<OutboundHttp.Request> captor = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(outbound).execute(eq("crm"), captor.capture());
        assertThat(captor.getValue().method()).isEqualTo(HttpMethod.POST);
        assertThat(captor.getValue().headers()).containsEntry("Authorization", "Bearer tok")
                .containsEntry("X-Env", "prod").containsEntry("X-Req", "1");
        assertThat(response).isEqualTo(new HttpConnectorResponse(200, true, "application/json", "{\"id\":1}", false));
        assertThat(request.toString()).isEqualTo("HttpConnectorRequest[key=CRM, method=POST]");

        when(outbound.execute(eq("crm"), any()))
                .thenReturn(new OutboundHttp.Response(404, "text/plain", "nope", true, null));
        HttpConnectorResponse failed = service.call(member, new HttpConnectorRequest("crm", "GET", BASE + "/x", null, null));
        assertThat(failed.ok()).isFalse();
        assertThat(failed.truncated()).isTrue();

        when(outbound.execute(eq("crm"), any()))
                .thenReturn(new OutboundHttp.Response(199, "text/plain", "", false, null));
        assertThat(service.call(member, new HttpConnectorRequest("crm", "GET", BASE + "/x", null, null)).ok()).isFalse();
    }

    @Test
    void callSupportsHeaderAndQueryModesAndRejectsInvalidOrCorruptMetadata() {
        Map<String, Object> headerMeta = Map.of("kind", "http", "authType", "header", "baseUrl", BASE,
                "headerName", "X-Api-Key");
        when(access.use(member, "hdr", true)).thenReturn(granted("hdr", headerMeta, "k1", Map.of()));
        when(outbound.execute(eq("hdr"), any())).thenReturn(new OutboundHttp.Response(204, null, "", false, null));
        assertThat(service.call(member, new HttpConnectorRequest("hdr", "GET", BASE + "/a", null, null)).ok()).isTrue();

        Map<String, Object> queryMeta = Map.of("kind", "http", "authType", "query", "baseUrl", BASE,
                "paramName", "key");
        when(access.use(member, "qry", true)).thenReturn(granted("qry", queryMeta, "k2", Map.of()));
        when(outbound.execute(eq("qry"), any())).thenReturn(new OutboundHttp.Response(200, null, "ok", false, null));
        assertThat(service.call(member, new HttpConnectorRequest("qry", "GET", BASE + "/a", null, null)).ok()).isTrue();

        assertThatThrownBy(() -> service.call(member, new HttpConnectorRequest("google", "GET", BASE, null, null)))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.NOT_CONNECTED));
        verify(access).requireMember(member, true);

        when(access.use(member, "nothttp", true)).thenReturn(granted("nothttp", Map.of("kind", "other"), "t", Map.of()));
        assertThatThrownBy(() -> service.call(member, new HttpConnectorRequest("nothttp", "GET", BASE, null, null)))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.NOT_CONNECTED));

        List<Map<String, Object>> corruptMetas = List.of(
                Map.of("kind", "http", "authType", "bearer"),
                Map.of("kind", "http", "authType", "header", "baseUrl", BASE),
                Map.of("kind", "http", "authType", "query", "baseUrl", BASE),
                Map.of("kind", "http", "authType", "unknown", "baseUrl", BASE));
        for (Map<String, Object> bad : corruptMetas) {
            when(access.use(member, "bad", true)).thenReturn(granted("bad", bad, "t", Map.of()));
            assertThatThrownBy(() -> service.call(member, new HttpConnectorRequest("bad", "GET", BASE, null, null)))
                    .isInstanceOfSatisfying(ConnectorException.class,
                            ex -> assertThat(ex.reason()).isEqualTo(Reason.CREDENTIAL_UNREADABLE));
        }
    }
}
