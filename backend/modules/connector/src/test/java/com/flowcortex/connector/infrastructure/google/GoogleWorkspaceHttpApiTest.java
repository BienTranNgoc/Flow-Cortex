package com.flowcortex.connector.infrastructure.google;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.application.google.GoogleProperties;
import com.flowcortex.connector.application.google.GoogleWorkspaceApi.BytesReply;
import com.flowcortex.connector.application.google.GoogleWorkspaceApi.Fault;
import com.flowcortex.connector.application.google.GoogleWorkspaceApi.RefreshResult;
import com.flowcortex.connector.application.google.GoogleWorkspaceApi.Reply;
import com.flowcortex.connector.application.google.GoogleWorkspaceApi.TokenGrant;
import com.flowcortex.connector.infrastructure.OutboundHttp;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;

class GoogleWorkspaceHttpApiTest {

    private final OutboundHttp http = mock(OutboundHttp.class);
    private final GoogleProperties properties = new GoogleProperties(true, "cid", "csec",
            "https://app.example/callback", "/integrations", Duration.ofSeconds(12),
            URI.create("https://auth.example/o/oauth2/v2/auth"),
            URI.create("https://oauth.example/"),
            URI.create("https://api.example"),
            URI.create("https://sheets.example/"));
    private final GoogleWorkspaceHttpApi api = new GoogleWorkspaceHttpApi(http, properties);

    private static OutboundHttp.Response ok(String body) {
        return new OutboundHttp.Response(200, "application/json", body, false, null);
    }

    @Test
    void exchangeCodePostsFormAndParsesTokenGrant() {
        when(http.execute(eq("google"), any())).thenReturn(ok(
                "{\"access_token\":\"a1\",\"refresh_token\":\"r1\",\"expires_in\":3600,\"scope\":\"s1  s2\"}"));

        TokenGrant grant = api.exchangeCode("c 1", "v1");

        ArgumentCaptor<OutboundHttp.Request> captor = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(http).execute(eq("google"), captor.capture());
        OutboundHttp.Request sent = captor.getValue();
        assertThat(sent.method()).isEqualTo(HttpMethod.POST);
        assertThat(sent.uri()).hasToString("https://oauth.example/token");
        assertThat(sent.headers()).containsEntry("Content-Type", "application/x-www-form-urlencoded");
        assertThat(new String(sent.body(), StandardCharsets.UTF_8))
                .contains("code=c%201", "code_verifier=v1", "client_id=cid", "client_secret=csec",
                        "grant_type=authorization_code");

        assertThat(grant.ok()).isTrue();
        assertThat(grant.accessToken()).isEqualTo("a1");
        assertThat(grant.refreshToken()).isEqualTo("r1");
        assertThat(grant.expiresInSeconds()).isEqualTo(3600L);
        assertThat(grant.scopes()).containsExactly("s1", "s2");
        assertThat(grant.fault()).isNull();
        assertThat(grant.toString()).doesNotContain("a1").doesNotContain("r1").contains("200");
    }

    @Test
    void exchangeCodeHandlesOAuthErrorAndBlankScopesAndMissingFields() {
        when(http.execute(eq("google"), any())).thenReturn(new OutboundHttp.Response(400, "application/json",
                "{\"error\":\"invalid_grant\",\"error_description\":\"expired\"}", false, Duration.ofSeconds(5)));

        TokenGrant failed = api.exchangeCode("c", "v");
        assertThat(failed.ok()).isFalse();
        assertThat(failed.fault()).isEqualTo(new Fault("invalid_grant", null, "expired"));
        assertThat(failed.retryAfter()).isEqualTo(Duration.ofSeconds(5));

        when(http.execute(eq("google"), any())).thenReturn(ok("{\"access_token\":\"a1\",\"expires_in\":60,\"scope\":\"  \"}"));
        assertThat(api.exchangeCode("c", "v").scopes()).isEmpty();

        when(http.execute(eq("google"), any())).thenReturn(ok("{\"access_token\":\"a1\",\"expires_in\":60}"));
        assertThat(api.exchangeCode("c", "v").scopes()).isEmpty();

        when(http.execute(eq("google"), any())).thenReturn(ok("{\"access_token\":\" \",\"expires_in\":60}"));
        assertThatThrownBy(() -> api.exchangeCode("c", "v"))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE));

        when(http.execute(eq("google"), any())).thenReturn(ok("{\"expires_in\":60}"));
        assertThatThrownBy(() -> api.exchangeCode("c", "v"))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE));

        when(http.execute(eq("google"), any())).thenReturn(ok("{\"access_token\":\"a1\",\"expires_in\":\"bad\"}"));
        assertThatThrownBy(() -> api.exchangeCode("c", "v"))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE));
    }

    @Test
    void refreshHandlesSuccessAndError() {
        when(http.execute(eq("google"), any())).thenReturn(ok(
                "{\"access_token\":\"a2\",\"refresh_token\":\"r2\",\"expires_in\":1800,\"scope\":\"s1\"}"));

        RefreshResult refreshed = api.refresh("r1");
        assertThat(refreshed.ok()).isTrue();
        assertThat(refreshed.accessToken()).isEqualTo("a2");
        assertThat(refreshed.refreshToken()).isEqualTo("r2");
        assertThat(refreshed.expiresInSeconds()).isEqualTo(1800L);
        assertThat(refreshed.scopes()).containsExactly("s1");
        assertThat(refreshed.toString()).isEqualTo("RefreshResult[status=200]");

        when(http.execute(eq("google"), any())).thenReturn(new OutboundHttp.Response(401, "application/json",
                "{\"error\":\"invalid_grant\"}", false, null));
        RefreshResult failed = api.refresh("r1");
        assertThat(failed.ok()).isFalse();
        assertThat(failed.fault()).isEqualTo(new Fault("invalid_grant", null, null));
    }

    @Test
    void revokePostsTokenToRevokeEndpoint() {
        when(http.execute(eq("google"), any())).thenReturn(ok(""));

        api.revoke("tok");

        ArgumentCaptor<OutboundHttp.Request> captor = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(http).execute(eq("google"), captor.capture());
        assertThat(captor.getValue().uri()).hasToString("https://oauth.example/revoke");
        assertThat(new String(captor.getValue().body(), StandardCharsets.UTF_8)).isEqualTo("token=tok");
    }

    @Test
    void userinfoDriveAndSheetsEndpointsBuildExpectedRequests() {
        when(http.execute(eq("google"), any())).thenReturn(ok("{\"email\":\"u@example.com\"}"));

        Reply info = api.userinfo("at");
        assertThat(info.ok()).isTrue();
        assertThat(info.body()).containsEntry("email", "u@example.com");
        assertThat(info.toString()).isEqualTo("Reply[status=200]");

        api.driveGet("at", "file/1");
        api.driveList("at", "trashed = false", "modifiedTime desc", 25, "next1");
        api.driveList("at", "trashed = false", "modifiedTime desc", 25, null);
        api.driveList("at", "trashed = false", "modifiedTime desc", 25, "   ");
        api.sheetsGet("at", "sheet-1");
        api.valuesGet("at", "sheet-1", "Tab 1!A1:B2");
        api.valuesAppend("at", "sheet-1", "Tab 1!A1", List.of(List.of("a", "b")));

        ArgumentCaptor<OutboundHttp.Request> captor = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(http, org.mockito.Mockito.times(8)).execute(eq("google"), captor.capture());
        List<OutboundHttp.Request> requests = captor.getAllValues();

        assertThat(requests.get(0).uri()).hasToString("https://api.example/oauth2/v2/userinfo");
        assertThat(requests.get(0).headers()).containsEntry("Authorization", "Bearer at");
        assertThat(requests.get(1).uri().toString()).contains("/drive/v3/files/file%2F1?");
        assertThat(requests.get(2).uri().toString()).contains("/drive/v3/files?").contains("pageToken=next1");
        assertThat(requests.get(3).uri().toString()).doesNotContain("pageToken=");
        assertThat(requests.get(4).uri().toString()).doesNotContain("pageToken=");
        assertThat(requests.get(5).uri().toString()).startsWith("https://sheets.example/v4/spreadsheets/sheet-1?");
        assertThat(requests.get(6).uri().toString()).contains("/values/Tab%201!A1:B2?valueRenderOption=FORMATTED_VALUE");
        assertThat(requests.get(7).method()).isEqualTo(HttpMethod.POST);
        assertThat(requests.get(7).headers()).containsEntry("Content-Type", "application/json");
        assertThat(requests.get(7).uri().toString()).contains(":append?");
        assertThat(new String(requests.get(7).body(), StandardCharsets.UTF_8))
                .contains("\"majorDimension\":\"ROWS\"", "\"values\":[[\"a\",\"b\"]]");
    }

    @Test
    void driveExportAndDownloadReadBytesAndParseErrorBodies() {
        when(http.executeBytes(eq("google"), any(), eq(1024)))
                .thenReturn(new OutboundHttp.BytesResponse(200, "text/plain", "hi".getBytes(StandardCharsets.UTF_8), false, null));

        BytesReply exported = api.driveExport("at", "f1", "text/plain", 1024);
        assertThat(exported.ok()).isTrue();
        assertThat(exported.body()).asString().isEqualTo("hi");
        assertThat(exported.fault()).isNull();
        assertThat(exported.toString()).isEqualTo("BytesReply[status=200, bytes=2, overLimit=false]");

        when(http.executeBytes(eq("google"), any(), eq(512)))
                .thenReturn(new OutboundHttp.BytesResponse(404, "application/json",
                        "{\"error\":{\"message\":\"gone\",\"errors\":[{\"reason\":\"notFound\",\"domain\":\"global\"}]}}"
                                .getBytes(StandardCharsets.UTF_8),
                        false, null));
        BytesReply missing = api.driveDownload("at", "f2", 512);
        assertThat(missing.ok()).isFalse();
        assertThat(missing.fault()).isEqualTo(new Fault("notFound", "global", "gone"));

        when(http.executeBytes(eq("google"), any(), eq(512)))
                .thenReturn(new OutboundHttp.BytesResponse(500, "text/html", new byte[512], true, null));
        assertThatThrownBy(() -> api.driveDownload("at", "f2", 512))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE));
    }

    @Test
    void parseHandlesTruncatedEmptyNullAndMalformedJson() {
        when(http.execute(eq("google"), any()))
                .thenReturn(new OutboundHttp.Response(200, "application/json", "{}", true, null));
        assertThatThrownBy(() -> api.userinfo("at"))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE));

        when(http.execute(eq("google"), any())).thenReturn(ok("not-json"));
        assertThatThrownBy(() -> api.userinfo("at"))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE));

        when(http.execute(eq("google"), any())).thenReturn(ok(null));
        assertThat(api.userinfo("at").body()).isEmpty();

        when(http.execute(eq("google"), any())).thenReturn(ok("   "));
        assertThat(api.userinfo("at").body()).isEmpty();

        when(http.execute(eq("google"), any())).thenReturn(ok("null"));
        assertThat(api.userinfo("at").body()).isEmpty();
    }

    @Test
    void faultExtractsReasonFromErrorsThenDetailsThenStatus() {
        when(http.execute(eq("google"), any())).thenReturn(new OutboundHttp.Response(403, "application/json",
                "{\"error\":{\"message\":\"denied\",\"errors\":[{\"reason\":\"forbidden\",\"domain\":\"usageLimits\"}]}}",
                false, null));
        assertThat(api.userinfo("at").fault()).isEqualTo(new Fault("forbidden", "usageLimits", "denied"));

        when(http.execute(eq("google"), any())).thenReturn(new OutboundHttp.Response(403, "application/json",
                "{\"error\":{\"message\":\"d\",\"errors\":[],\"details\":[{\"reason\":\"API_DISABLED\"}]}}",
                false, null));
        assertThat(api.userinfo("at").fault()).isEqualTo(new Fault("API_DISABLED", null, "d"));

        when(http.execute(eq("google"), any())).thenReturn(new OutboundHttp.Response(403, "application/json",
                "{\"error\":{\"message\":\"s\",\"errors\":[\"not-a-map\"],\"details\":[\"x\"],\"status\":\"PERMISSION_DENIED\"}}",
                false, null));
        assertThat(api.userinfo("at").fault()).isEqualTo(new Fault("PERMISSION_DENIED", null, "s"));

        when(http.execute(eq("google"), any())).thenReturn(new OutboundHttp.Response(400, "application/json",
                "{\"error\":123}", false, null));
        assertThat(api.userinfo("at").fault()).isNull();

        when(http.execute(eq("google"), any())).thenReturn(new OutboundHttp.Response(199, "application/json",
                "{}", false, null));
        Reply low = api.userinfo("at");
        assertThat(low.ok()).isFalse();
        assertThat(low.fault()).isNull();
    }

    @Test
    void recordOkBoundariesCoverLowerAndUpperBounds() {
        assertThat(new TokenGrant(199, null, null, 0, List.of(), null, null).ok()).isFalse();
        assertThat(new TokenGrant(300, null, null, 0, List.of(), null, null).ok()).isFalse();
        assertThat(new RefreshResult(199, null, null, 0, List.of(), null, null).ok()).isFalse();
        assertThat(new RefreshResult(300, null, null, 0, List.of(), null, null).ok()).isFalse();
        assertThat(new Reply(300, Map.of(), null, null).ok()).isFalse();
        assertThat(new BytesReply(199, null, new byte[0], false, null, null).ok()).isFalse();
        assertThat(new BytesReply(300, null, new byte[0], false, null, null).ok()).isFalse();
    }
}
