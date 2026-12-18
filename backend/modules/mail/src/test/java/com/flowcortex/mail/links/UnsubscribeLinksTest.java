package com.flowcortex.mail.links;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.mail.api.MailKey;
import com.flowcortex.mail.api.MailRecipientDirectory;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UnsubscribeLinksTest {

    private final UnsubscribeTokens tokens = new UnsubscribeTokens("0123456789abcdef0123456789abcdef");
    private final UnsubscribeLinkRepository repository = mock(UnsubscribeLinkRepository.class);
    private final MailRecipientDirectory recipients = mock(MailRecipientDirectory.class);
    private final UUID memberId = UUID.randomUUID();
    private final UUID linkId = UUID.randomUUID();

    private final UnsubscribeLinks links =
            new UnsubscribeLinks(tokens, repository, recipients, "  https://app.example/  ");

    @Test
    void stateDelegatesToRepository() {
        when(repository.state(memberId)).thenReturn(new LinkState(true, false));

        assertThat(links.state(memberId)).isEqualTo(new LinkState(true, false));
    }

    @Test
    void forSendBuildsFooterAndOneClickUrlsWithoutTrailingSlash() {
        when(repository.ensureLinkId(memberId)).thenReturn(linkId);

        UnsubscribeLink link = links.forSend(memberId, LinkList.CARE, MailKey.RESET_PASSWORD);
        String expectedToken = tokens.mint(linkId, LinkList.CARE);

        assertThat(link.footerUrl())
                .isEqualTo("https://app.example/email/unsubscribe/" + expectedToken + "?src=reset-password");
        assertThat(link.oneClickUrl())
                .isEqualTo("https://app.example/api/v1/email-links/" + expectedToken + "/one-click?src=reset-password");
    }

    @Test
    void handlesNullAndSlashlessPublicUrl() {
        UnsubscribeLinks nullUrlLinks = new UnsubscribeLinks(tokens, repository, recipients, null);
        UnsubscribeLinks cleanUrlLinks = new UnsubscribeLinks(tokens, repository, recipients, "https://app.example");
        when(repository.ensureLinkId(memberId)).thenReturn(linkId);

        assertThat(nullUrlLinks.forSend(memberId, LinkList.MARKETING, MailKey.ACTIVATION).footerUrl())
                .startsWith("/email/unsubscribe/");
        assertThat(cleanUrlLinks.forSend(memberId, LinkList.MARKETING, MailKey.ACTIVATION).footerUrl())
                .startsWith("https://app.example/email/unsubscribe/");
    }

    @Test
    void viewReturnsMaskedEmailAndStateOrEmptyWhenUnresolvable() {
        String token = tokens.mint(linkId, LinkList.CARE);
        when(repository.find(linkId))
                .thenReturn(Optional.of(new UnsubscribeLinkRepository.LinkRow(linkId, memberId, new LinkState(true, false))));
        when(recipients.emailOf(memberId)).thenReturn(Optional.of("alice@example.com"));

        assertThat(links.view(token))
                .contains(new UnsubscribeLinks.Viewed(memberId, LinkList.CARE, true, MaskedEmail.of("alice@example.com")));

        assertThat(links.view("invalid")).isEmpty();

        when(repository.find(linkId)).thenReturn(Optional.empty());
        assertThat(links.view(token)).isEmpty();

        when(repository.find(linkId))
                .thenReturn(Optional.of(new UnsubscribeLinkRepository.LinkRow(linkId, memberId, LinkState.NONE)));
        when(recipients.emailOf(memberId)).thenReturn(Optional.empty());
        assertThat(links.view(token)).isEmpty();
    }

    @Test
    void applyFiltersSrcToCatalogKeysAndPersistsChange() {
        String token = tokens.mint(linkId, LinkList.MARKETING);
        when(repository.find(linkId))
                .thenReturn(Optional.of(new UnsubscribeLinkRepository.LinkRow(linkId, memberId, LinkState.NONE)));
        when(recipients.emailOf(memberId)).thenReturn(Optional.of("alice@example.com"));
        when(repository.apply(linkId, memberId, LinkList.MARKETING, LinkSource.FOOTER_LINK, "reset-password"))
                .thenReturn(true);
        when(repository.apply(linkId, memberId, LinkList.MARKETING, LinkSource.ONE_CLICK, null))
                .thenReturn(false);

        assertThat(links.apply(token, LinkSource.FOOTER_LINK, "reset-password"))
                .contains(new UnsubscribeLinks.Applied(memberId, LinkList.MARKETING, true, MaskedEmail.of("alice@example.com")));
        assertThat(links.apply(token, LinkSource.ONE_CLICK, "not-a-key"))
                .contains(new UnsubscribeLinks.Applied(memberId, LinkList.MARKETING, false, MaskedEmail.of("alice@example.com")));
        assertThat(links.apply(token, LinkSource.ONE_CLICK, null))
                .contains(new UnsubscribeLinks.Applied(memberId, LinkList.MARKETING, false, MaskedEmail.of("alice@example.com")));
        assertThat(links.apply("invalid", LinkSource.ONE_CLICK, null)).isEmpty();

        verify(repository).apply(linkId, memberId, LinkList.MARKETING, LinkSource.FOOTER_LINK, "reset-password");
    }
}
