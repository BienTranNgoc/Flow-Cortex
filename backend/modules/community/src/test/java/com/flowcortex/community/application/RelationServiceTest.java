package com.flowcortex.community.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.community.infrastructure.MemberRepository;
import com.flowcortex.community.infrastructure.MemberRepository.Member;
import com.flowcortex.community.infrastructure.MemberRepository.Target;
import com.flowcortex.community.infrastructure.RelationRepository;
import com.flowcortex.community.infrastructure.RelationRepository.Block;
import com.flowcortex.notification.api.GroupedNotification;
import com.flowcortex.shared.ratelimit.InMemoryRateLimitStore;
import com.flowcortex.shared.ratelimit.RateLimitTelemetry;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.UserDirectory;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.transaction.PlatformTransactionManager;

class RelationServiceTest {

    /** 01:30 on the 24th in Vietnam. */
    private static final Instant NOW = Instant.parse("2026-12-23T18:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);

    private final MemberRepository members = mock(MemberRepository.class);
    private final RelationRepository relations = mock(RelationRepository.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final CommunityProperties properties = new CommunityProperties(true, 1, 5);
    private final RelationService service = new RelationService(members, relations,
            new FollowNotices(relations, users, events, clock),
            new RateLimiters(List.of(new CommunityConfig().communityFollowLimit(properties),
                    new CommunityConfig().communityVisitorReadLimit(properties)), new InMemoryRateLimitStore(clock),
                    mock(RateLimitTelemetry.class)),
            mock(PlatformTransactionManager.class), clock);
    private final UUID caller = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @BeforeEach
    void bothHaveAPage() {
        visible("ann", other, false);
        when(members.isListed(caller)).thenReturn(true);
        when(users.findNamesByIds(Set.of(caller))).thenReturn(Map.of(caller, "Ben"));
        when(relations.insertFollow(caller, other, NOW)).thenReturn(true);
        when(relations.claimNotice(other, caller, TODAY)).thenReturn(true);
        when(relations.noticesOn(other, TODAY)).thenReturn(1);
    }

    private void visible(String username, UUID id, boolean following) {
        when(members.findVisible(username, caller)).thenReturn(Optional.of(new Member(id, username, "Ann", NOW, "",
                "followers", "show", following, following, false)));
    }

    @Test
    void theFirstFollowerOfADayIsNamedAndLaterOnesAreCounted() {
        ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);

        service.follow(caller, "ann");
        when(relations.noticesOn(other, TODAY)).thenReturn(3);
        new FollowNotices(relations, users, events, clock).announce(other, "ann", caller);

        verify(events, org.mockito.Mockito.times(2)).publishEvent(published.capture());
        GroupedNotification first = (GroupedNotification) published.getAllValues().get(0);
        GroupedNotification third = (GroupedNotification) published.getAllValues().get(1);
        assertThat(first.size()).isEqualTo(1);
        assertThat(first.notification().args()).containsExactly("Ben");
        assertThat(first.notification().link()).isEqualTo("/u/ann?list=followers");
        assertThat(third.size()).isEqualTo(3);
        assertThat(third.notification().args()).containsExactly("Ben", 2);
        assertThat(third.notification().id()).isEqualTo(first.notification().id());
    }

    @Test
    void aFollowerAlreadyAnnouncedTodayIsNotAnnouncedAgain() {
        when(relations.claimNotice(other, caller, TODAY)).thenReturn(false);

        service.follow(caller, "ann");

        verify(relations).insertFollow(caller, other, NOW);
        verifyNoInteractions(events);
    }

    @Test
    void theBlockIsCheckedAgainUnderTheLock() {
        when(relations.blockedEitherWay(caller, other)).thenReturn(true);

        assertThatThrownBy(() -> service.follow(caller, "ann")).isInstanceOf(NotFoundException.class);

        InOrder order = inOrder(relations);
        order.verify(relations).lockPair(caller, other);
        order.verify(relations).blockedEitherWay(caller, other);
        verify(relations, never()).insertFollow(any(), any(), any());
    }

    @Test
    void theHourlyLimitRefusesWithAWait() {
        service.follow(caller, "ann");

        assertThatThrownBy(() -> service.follow(caller, "ann"))
                .isInstanceOfSatisfying(CommunityRateLimitedException.class, e ->
                        assertThat(e.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("3600"));
    }

    @Test
    void anExistingFollowChangesNothing() {
        visible("ann", other, true);

        service.follow(caller, "ann");

        verifyNoInteractions(relations);
    }

    @Test
    void oneselfAMissingMemberAndACallerWithoutAPageAreRefused() {
        visible("me", caller, false);
        when(members.findBlockable("me", caller)).thenReturn(Optional.of(new Target(caller, "me", "Me")));

        assertThatThrownBy(() -> service.follow(caller, "me")).isInstanceOf(UnprocessableEntityException.class);
        assertThatThrownBy(() -> service.block(caller, "me")).isInstanceOf(UnprocessableEntityException.class);
        assertThatThrownBy(() -> service.follow(caller, "gone")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.block(caller, "gone")).isInstanceOf(NotFoundException.class);
        when(members.isListed(caller)).thenReturn(false);
        assertThatThrownBy(() -> service.follow(caller, "ann"))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        e -> assertThat(e.getCode()).isEqualTo("COMMUNITY_PROFILE_REQUIRED"));
        verifyNoInteractions(relations);
    }

    @Test
    void aBlockRemovesFollowsUnderTheSameLock() {
        Block stored = new Block(UUID.randomUUID(), "ann", "Ann", NOW);
        when(members.findBlockable("ann", caller)).thenReturn(Optional.of(new Target(other, "ann", "Ann")));
        when(relations.block(caller, other, "ann", "Ann", NOW)).thenReturn(stored);

        assertThat(service.block(caller, "ann")).isEqualTo(stored);

        InOrder order = inOrder(relations);
        order.verify(relations).lockPair(caller, other);
        order.verify(relations).deleteFollowsBetween(caller, other);
        order.verify(relations).block(caller, other, "ann", "Ann", NOW);
        verifyNoInteractions(events);
    }

    @Test
    void blocksArePagedAndAnotherMembersBlockIsUnknown() {
        Block first = new Block(UUID.randomUUID(), "ann", "Ann", NOW);
        when(relations.blocks(any(), any(), any(), anyInt())).thenReturn(List.of(first, first));

        assertThat(service.blocks(caller, null, 1).items()).containsExactly(first);
        assertThatThrownBy(() -> service.unblock(caller, first.id())).isInstanceOf(NotFoundException.class);
        service.unfollow(caller, "ann");
        verify(relations).deleteFollow(caller, "ann");
    }
}
