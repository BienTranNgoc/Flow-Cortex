package com.flowcortex.community.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.community.application.CommunityConfig;
import com.flowcortex.community.application.CommunityProperties;
import com.flowcortex.community.application.CommunityRateLimitedException;
import com.flowcortex.community.application.CursorPage;
import com.flowcortex.community.application.MemberProfileService;
import com.flowcortex.community.application.MemberProfileService.MemberLine;
import com.flowcortex.community.application.MemberProfileService.ProfileView;
import com.flowcortex.community.application.MemberProfileService.Stats;
import com.flowcortex.community.application.RelationService;
import com.flowcortex.community.infrastructure.MemberRepository.Side;
import com.flowcortex.community.infrastructure.RelationRepository.Block;
import com.flowcortex.shared.ratelimit.InMemoryRateLimitStore;
import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import com.flowcortex.shared.ratelimit.RateLimitTelemetry;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;

class CommunityControllersTest {

    private final MemberProfileService profiles = mock(MemberProfileService.class);
    private final RelationService relations = mock(RelationService.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final CommunityCaller caller = new CommunityCaller(users, new RateLimiters(
            List.of(new RateLimitDefinition(CommunityConfig.VISITOR_READ, 1, Duration.ofMinutes(1))),
            new InMemoryRateLimitStore(), mock(RateLimitTelemetry.class)));
    private final CommunityMembersController members = new CommunityMembersController(profiles, relations, caller);
    private final OwnCommunityController own = new OwnCommunityController(profiles, relations, caller);
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final Jwt jwt = mock(Jwt.class);
    private final UUID id = UUID.randomUUID();

    @BeforeEach
    void signedIn() {
        when(jwt.getSubject()).thenReturn(id.toString());
        when(users.findById(id)).thenReturn(Optional.of(new CurrentUser(id, id, "a@example.com", "Ann", "MEMBER",
                "ACTIVE", true, false)));
    }

    private static ProfileView view(Stats stats) {
        return new ProfileView("ann", "Ann", "bio", YearMonth.of(2026, 12), false, false, true, false, true, stats);
    }

    @Test
    void hiddenNumbersAreAbsentNotZero() {
        when(profiles.view("ann", id)).thenReturn(view(new Stats(3, 2, 1)), view(null));

        assertThat(members.get(jwt, "ann", request).followerCount()).isEqualTo(3);
        CommunityMembersController.MemberProfileResponse hidden = members.get(jwt, "ann", request);

        assertThat(hidden.joinedMonth()).isEqualTo("2026-12");
        assertThat(hidden.followerCount()).isNull();
        assertThat(hidden.followingCount()).isNull();
        assertThat(hidden.workflowCount()).isNull();
    }

    @Test
    void aVisitorSpendsTheAddressBudgetAndAMemberDoesNot() {
        when(profiles.view("ann", null)).thenReturn(view(null));
        when(profiles.view("ann", id)).thenReturn(view(null));

        members.get(null, "ann", request);

        assertThatThrownBy(() -> members.get(null, "ann", request)).isInstanceOf(CommunityRateLimitedException.class);
        assertThat(members.get(jwt, "ann", request).username()).isEqualTo("ann");
    }

    @Test
    void listsAndBlocksCarryNoMemberId() {
        Block block = new Block(UUID.randomUUID(), "ben", "Ben", Instant.EPOCH);
        when(profiles.members(Side.FOLLOWERS, "ann", id, null, 20)).thenReturn(
                new CursorPage<>(List.of(new MemberLine("ben", "Ben", false, true, false, false)), "next"));
        when(relations.block(id, "ben")).thenReturn(block);
        when(relations.blocks(id, null, 20)).thenReturn(new CursorPage<>(List.of(block), null));

        CommunityMembersController.CommunityMemberPage page = members.followers(jwt, "ann", null, 20, request);

        assertThat(page.nextCursor()).isEqualTo("next");
        assertThat(page.items()).extracting(CommunityMembersController.CommunityMember::username).containsExactly("ben");
        assertThat(members.block(jwt, "ben").id()).isEqualTo(block.id());
        assertThat(own.blocks(jwt, null, 20).items()).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theSwitchRefusesWith503WhileOff() {
        ObjectProvider<CommunityProperties> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(new CommunityProperties(false, 1, 1, 1, 1),
                new CommunityProperties(true, 1, 1, 1, 1));
        CommunitySwitchInterceptor interceptor = new CommunitySwitchInterceptor(provider);

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(), this))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), this)).isTrue();
    }
}
