package com.flowcortex.mail.links;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.mail.api.MailCategory;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MemberMailSubscriptionsTest {

    private final UnsubscribeLinkRepository repository = mock(UnsubscribeLinkRepository.class);
    private final MemberMailSubscriptions subscriptions = new MemberMailSubscriptions(repository);
    private final UUID memberId = UUID.randomUUID();
    private final UUID linkId = UUID.randomUUID();

    @Test
    void subscribedReflectsInvertedUnsubscribeState() {
        when(repository.state(memberId)).thenReturn(new LinkState(true, false));

        assertThat(subscriptions.subscribed(memberId, MailCategory.CARE)).isFalse();
        assertThat(subscriptions.subscribed(memberId, MailCategory.PROMOTIONAL)).isTrue();
    }

    @Test
    void resubscribingWhenAlreadySubscribedDoesNothing() {
        when(repository.state(memberId)).thenReturn(LinkState.NONE);

        assertThat(subscriptions.setSubscribed(memberId, MailCategory.CARE, true)).isFalse();
        verify(repository).state(memberId);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void resubscribingWhenUnsubscribedClearsColumn() {
        when(repository.state(memberId)).thenReturn(new LinkState(false, true));
        when(repository.ensureLinkId(memberId)).thenReturn(linkId);
        when(repository.clear(linkId, memberId, LinkList.MARKETING, LinkSource.PREFERENCES)).thenReturn(true);

        assertThat(subscriptions.setSubscribed(memberId, MailCategory.PROMOTIONAL, true)).isTrue();
        verify(repository).clear(linkId, memberId, LinkList.MARKETING, LinkSource.PREFERENCES);
    }

    @Test
    void unsubscribingAppliesPreferenceChange() {
        when(repository.ensureLinkId(memberId)).thenReturn(linkId);
        when(repository.apply(linkId, memberId, LinkList.CARE, LinkSource.PREFERENCES, null)).thenReturn(true);

        assertThat(subscriptions.setSubscribed(memberId, MailCategory.CARE, false)).isTrue();
        verify(repository).apply(linkId, memberId, LinkList.CARE, LinkSource.PREFERENCES, null);
    }

    @Test
    void transactionalCategoryIsRejected() {
        assertThatThrownBy(() -> subscriptions.subscribed(memberId, MailCategory.TRANSACTIONAL))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> subscriptions.setSubscribed(memberId, MailCategory.TRANSACTIONAL, false))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
