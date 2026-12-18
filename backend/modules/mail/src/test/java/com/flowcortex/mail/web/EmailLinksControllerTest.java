package com.flowcortex.mail.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.mail.links.LinkList;
import com.flowcortex.mail.links.LinkSource;
import com.flowcortex.mail.links.UnsubscribeLinks;
import com.flowcortex.mail.links.UnsubscribeTokens;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class EmailLinksControllerTest {

    private final UnsubscribeLinks links = mock(UnsubscribeLinks.class);
    private final UnsubscribeTokens tokens = new UnsubscribeTokens("0123456789abcdef0123456789abcdef");
    private final EmailLinkRateLimiter limiter = mock(EmailLinkRateLimiter.class);
    private final LinkActionLog actions = mock(LinkActionLog.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final UUID memberId = UUID.randomUUID();
    private final UUID linkId = UUID.randomUUID();

    private EmailLinksController controller;

    @BeforeEach
    void setUp() {
        controller = new EmailLinksController(links, tokens, limiter, actions);
        when(request.getRemoteAddr()).thenReturn("203.0.113.10");
        when(limiter.tryAcquire(anyString(), anyString())).thenReturn(Optional.empty());
    }

    @Test
    void viewReturnsDetailsAndRecordsViewed() {
        String token = tokens.mint(linkId, LinkList.CARE);
        when(links.view(token)).thenReturn(
                Optional.of(new UnsubscribeLinks.Viewed(memberId, LinkList.CARE, false, "a***@example.com")));

        EmailLinksController.EmailLinkView view = controller.view(token, request);

        assertThat(view).isEqualTo(new EmailLinksController.EmailLinkView(true, "care", false, "a***@example.com"));
        verify(actions).record(LinkActionLog.Outcome.VIEWED, LinkList.CARE, null, null, memberId);
    }

    @Test
    void viewUnknownTokenRecordsInvalidAndThrows404() {
        when(links.view("bad-token")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.view("bad-token", request))
                .isInstanceOf(EmailLinkInvalidException.class)
                .satisfies(ex -> assertThat(((EmailLinkInvalidException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND));
        verify(actions).record(LinkActionLog.Outcome.INVALID, null, null, null, null);
    }

    @Test
    void unsubscribeRecordsAppliedWithValidCatalogSource() {
        String token = tokens.mint(linkId, LinkList.CARE);
        when(links.apply(token, LinkSource.FOOTER_LINK, "reset-password")).thenReturn(
                Optional.of(new UnsubscribeLinks.Applied(memberId, LinkList.CARE, true, "a***@example.com")));

        EmailLinksController.EmailLinkUnsubscribed response =
                controller.unsubscribe(token, "reset-password", request);

        assertThat(response).isEqualTo(
                new EmailLinksController.EmailLinkUnsubscribed(true, "care", "a***@example.com"));
        verify(actions).record(
                LinkActionLog.Outcome.APPLIED, LinkList.CARE, LinkSource.FOOTER_LINK, "reset-password", memberId);
    }

    @Test
    void unsubscribeAlreadyUnsubscribedDropsUnknownSource() {
        String token = tokens.mint(linkId, LinkList.MARKETING);
        when(links.apply(token, LinkSource.FOOTER_LINK, "unknown-key")).thenReturn(
                Optional.of(new UnsubscribeLinks.Applied(memberId, LinkList.MARKETING, false, "a***@example.com")));

        EmailLinksController.EmailLinkUnsubscribed response =
                controller.unsubscribe(token, "unknown-key", request);

        assertThat(response.list()).isEqualTo("marketing");
        verify(actions).record(
                LinkActionLog.Outcome.ALREADY, LinkList.MARKETING, LinkSource.FOOTER_LINK, null, memberId);
    }

    @Test
    void oneClickRecordsOneClickSourceWithNullSrc() {
        String token = tokens.mint(linkId, LinkList.MARKETING);
        when(links.apply(token, LinkSource.ONE_CLICK, null)).thenReturn(
                Optional.of(new UnsubscribeLinks.Applied(memberId, LinkList.MARKETING, true, "a***@example.com")));

        EmailLinksController.EmailLinkOneClick response = controller.oneClick(token, null, request);

        assertThat(response).isEqualTo(new EmailLinksController.EmailLinkOneClick(true));
        verify(actions).record(LinkActionLog.Outcome.APPLIED, LinkList.MARKETING, LinkSource.ONE_CLICK, null, memberId);
    }

    @Test
    void applyUnknownTokenThrows404() {
        when(links.apply(anyString(), any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.oneClick("bad", null, request))
                .isInstanceOf(EmailLinkInvalidException.class);
        verify(actions).record(LinkActionLog.Outcome.INVALID, null, null, null, null);
    }

    @Test
    void rateLimitedVerifiedTokenLogsListAndSetsRetryAfter() {
        String token = tokens.mint(linkId, LinkList.MARKETING);
        when(limiter.tryAcquire(anyString(), anyString())).thenReturn(Optional.of(Duration.ofMillis(1200)));

        assertThatThrownBy(() -> controller.view(token, request))
                .isInstanceOf(EmailLinkRateLimitedException.class)
                .satisfies(ex -> {
                    EmailLinkRateLimitedException limited = (EmailLinkRateLimitedException) ex;
                    assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
                    assertThat(limited.getBody().getProperties()).containsEntry("retryAfterSeconds", 2L);
                });
        verify(actions).record(LinkActionLog.Outcome.RATE_LIMITED, LinkList.MARKETING, null, null, null);
        verifyNoInteractions(links);
    }

    @Test
    void rateLimitedUnverifiedTokenLogsNullListAndRoundsUpToAtLeastOneSecond() {
        when(limiter.tryAcquire(anyString(), anyString())).thenReturn(Optional.of(Duration.ofNanos(500)));

        assertThatThrownBy(() -> controller.unsubscribe("tampered", null, request))
                .isInstanceOf(EmailLinkRateLimitedException.class)
                .satisfies(ex -> {
                    EmailLinkRateLimitedException limited = (EmailLinkRateLimitedException) ex;
                    assertThat(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
                    assertThat(limited.getBody().getProperties()).containsEntry("retryAfterSeconds", 1L);
                });
        verify(actions).record(LinkActionLog.Outcome.RATE_LIMITED, null, null, null, null);
        verifyNoInteractions(links);
    }
}
