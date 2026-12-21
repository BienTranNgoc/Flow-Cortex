package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.support.request.RequestController.CreateRequest;
import com.flowcortex.support.request.RequestController.ReplyRequest;
import com.flowcortex.support.request.RequestController.UploadRequest;
import com.flowcortex.support.request.RequestService.NewRequest;
import com.flowcortex.support.request.RequestViews.Count;
import com.flowcortex.support.request.RequestViews.Detail;
import com.flowcortex.support.request.RequestViews.Summary;
import com.flowcortex.support.request.RequestViews.UploadGrantView;
import com.flowcortex.support.web.SupportCaller;
import com.flowcortex.user.api.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

class RequestControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final RequestService requests = mock(RequestService.class);
    private final AttachmentService attachments = mock(AttachmentService.class);
    private final SupportCaller caller = mock(SupportCaller.class);
    private final RequestController controller = new RequestController(requests, attachments, caller);
    private final Jwt jwt = mock(Jwt.class);
    private final UUID memberId = UUID.randomUUID();
    private final Detail detail = new Detail(1L, "credit", "Subject", "new", null, false, NOW, NOW, null, List.of());

    @BeforeEach
    void setUp() {
        when(caller.require(jwt)).thenReturn(
                new CurrentUser(memberId, memberId, "m@example.com", "M", "MEMBER", "ACTIVE", true, false));
    }

    @Test
    void uploadReturnsCreatedGrantViewWithRedactedToString() {
        UUID uploadId = UUID.randomUUID();
        UploadGrant grant = new UploadGrant(uploadId, "https://upload.example/secret", "PUT",
                Map.of("Content-Type", "image/png"), NOW, AttachmentService.MAX_BYTES);
        when(attachments.grant(memberId, "photo.png", 1024L)).thenReturn(grant);

        ResponseEntity<UploadGrantView> response = controller.upload(jwt, new UploadRequest("photo.png", 1024L));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().uploadId()).isEqualTo(uploadId);
        assertThat(response.getBody().maxBytes()).isEqualTo(AttachmentService.MAX_BYTES);
        assertThat(response.getBody().toString()).doesNotContain("secret").contains("<redacted>");
    }

    @Test
    void createUsesVietnameseWhenAcceptLanguageMissingOrBlankAndRequestLocaleOtherwise() {
        UUID convId = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        CreateRequest body = new CreateRequest("credit", "Subject", "Description text", List.of(), convId);
        NewRequest expected = new NewRequest("credit", "Subject", "Description text", List.of(), convId);

        when(requests.create(memberId, expected, Optional.empty(), Locale.of("vi"))).thenReturn(detail);
        when(requests.create(memberId, expected, Optional.of(key.toString()), Locale.ENGLISH)).thenReturn(detail);

        MockHttpServletRequest noLang = new MockHttpServletRequest();
        ResponseEntity<Detail> r1 = controller.create(jwt, null, body, Locale.ENGLISH, noLang);
        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(r1.getBody()).isSameAs(detail);

        MockHttpServletRequest blankLang = new MockHttpServletRequest();
        blankLang.addHeader(HttpHeaders.ACCEPT_LANGUAGE, "   ");
        controller.create(jwt, null, body, Locale.ENGLISH, blankLang);

        MockHttpServletRequest enLang = new MockHttpServletRequest();
        enLang.addHeader(HttpHeaders.ACCEPT_LANGUAGE, "en-US");
        ResponseEntity<Detail> r2 = controller.create(jwt, key.toString(), body, Locale.ENGLISH, enLang);
        assertThat(r2.getBody()).isSameAs(detail);
        verify(requests).create(memberId, expected, Optional.of(key.toString()), Locale.ENGLISH);
    }

    @Test
    void listUnreadOpenReplyCancelAndConfirmDelegateToService() {
        Summary summary = new Summary(1L, "credit", "Subject", "new", true, NOW, NOW);
        UUID key = UUID.randomUUID();

        when(requests.list(memberId)).thenReturn(List.of(summary));
        when(requests.unreadCount(memberId)).thenReturn(3L);
        when(requests.open(memberId, 1L)).thenReturn(detail);
        when(requests.reply(memberId, 1L, "thanks", List.of(), Optional.of(key.toString()))).thenReturn(detail);
        when(requests.cancel(memberId, 1L)).thenReturn(detail);
        when(requests.confirm(memberId, 1L)).thenReturn(detail);

        assertThat(controller.list(jwt)).containsExactly(summary);
        assertThat(controller.unreadCount(jwt)).isEqualTo(new Count(3L));
        assertThat(controller.open(jwt, 1L)).isSameAs(detail);
        ResponseEntity<Detail> reply = controller.reply(jwt, 1L, key.toString(), new ReplyRequest("thanks", List.of()));
        assertThat(reply.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(reply.getBody()).isSameAs(detail);
        assertThat(controller.cancel(jwt, 1L)).isSameAs(detail);
        assertThat(controller.confirm(jwt, 1L)).isSameAs(detail);
    }
}
