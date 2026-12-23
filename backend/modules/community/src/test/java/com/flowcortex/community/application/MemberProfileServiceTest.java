package com.flowcortex.community.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.community.infrastructure.MemberRepository;
import com.flowcortex.community.infrastructure.MemberRepository.ListedMember;
import com.flowcortex.community.infrastructure.MemberRepository.Member;
import com.flowcortex.community.infrastructure.MemberRepository.Side;
import com.flowcortex.community.infrastructure.ProfileSettingsRepository;
import com.flowcortex.community.infrastructure.ProfileSettingsRepository.ProfileSettings;
import com.flowcortex.profile.api.ProfileAvatars;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.OwnProfile;
import com.flowcortex.user.api.OwnProfiles;
import com.flowcortex.workflow.api.PublishedWorkflows;
import com.flowcortex.workflow.api.PublishedWorkflows.PublishedWorkflow;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MemberProfileServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T18:30:00Z");

    private final MemberRepository members = mock(MemberRepository.class);
    private final ProfileSettingsRepository settings = mock(ProfileSettingsRepository.class);
    private final OwnProfiles ownProfiles = mock(OwnProfiles.class);
    private final ProfileAvatars avatars = mock(ProfileAvatars.class);
    private final PublishedWorkflows workflows = mock(PublishedWorkflows.class);
    private final MemberProfileService service = new MemberProfileService(members, settings, ownProfiles, avatars,
            workflows, Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID ann = UUID.randomUUID();
    private final UUID viewer = UUID.randomUUID();

    private void annShares(String activity, String stats, boolean liveFollower) {
        // The last evening of November in UTC is already December in Vietnam.
        when(members.findVisible(eq("ann"), any())).thenReturn(Optional.of(new Member(ann, "ann", "Ann",
                Instant.parse("2026-11-30T20:00:00Z"), "bio", activity, stats, true, liveFollower, false)));
    }

    @ParameterizedTest
    @CsvSource({"everyone,show,false,true", "followers,show,true,true", "followers,show,false,false",
        "only_me,show,true,false", "everyone,hide,true,false"})
    void theListsOpenByActivityAndNeverWithoutTheNumbers(String activity, String stats, boolean liveFollower,
            boolean open) {
        annShares(activity, stats, liveFollower);

        MemberProfileService.ProfileView view = service.view("ann", viewer);

        assertThat(view.listsOpen()).isEqualTo(open);
        assertThat(view.stats() != null).isEqualTo("show".equals(stats));
        assertThat(view.joined()).isEqualTo(YearMonth.of(2026, 12));
        if (!open) {
            assertThatThrownBy(() -> service.members(Side.FOLLOWERS, "ann", viewer, null, 20))
                    .isInstanceOf(NotFoundException.class);
        }
    }

    @Test
    void theOwnerSeesEverythingOnTheirOwnPage() {
        annShares("only_me", "hide", false);
        when(members.count(Side.FOLLOWERS, ann, ann)).thenReturn(4L);

        MemberProfileService.ProfileView view = service.view("ann", ann);

        assertThat(view.self()).isTrue();
        assertThat(view.listsOpen()).isTrue();
        assertThat(view.stats().followers()).isEqualTo(4);
    }

    @Test
    void aListAsksForAvatarsOfOpenMembersOnly() {
        annShares("everyone", "show", false);
        UUID open = UUID.randomUUID();
        UUID closed = UUID.randomUUID();
        when(members.list(Side.FOLLOWERS, ann, viewer, null, null, 3)).thenReturn(List.of(
                new ListedMember(UUID.randomUUID(), NOW, open, "open", "Open", true, false),
                new ListedMember(UUID.randomUUID(), NOW, closed, "closed", "Closed", false, false)));
        when(avatars.present(Set.of(open))).thenReturn(Set.of(open));

        CursorPage<MemberProfileService.MemberLine> page = service.members(Side.FOLLOWERS, "ann", viewer, null, 2);

        assertThat(page.nextCursor()).isNull();
        assertThat(page.items()).extracting(MemberProfileService.MemberLine::hasAvatar).containsExactly(true, false);
    }

    @Test
    void workflowsArePagedAndAMissingAvatarIsNotFound() {
        annShares("everyone", "show", false);
        PublishedWorkflow workflow = new PublishedWorkflow(UUID.randomUUID(), "Flow", NOW);
        when(workflows.of(ann, null, null, 2)).thenReturn(List.of(workflow, workflow));
        when(avatars.open(ann)).thenReturn(Optional.empty());

        CursorPage<PublishedWorkflow> page = service.workflows("ann", viewer, null, 1);

        assertThat(PageCursor.decode(page.nextCursor())).isEqualTo(new PageCursor(NOW, workflow.id()));
        assertThatThrownBy(() -> service.avatar("ann", viewer)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void switchingOnNeedsAUsernameAndTheBioIsPlainText() {
        when(ownProfiles.get(ann)).thenReturn(new OwnProfile("Ann", null, null, null, null));

        assertThatThrownBy(() -> service.saveSettings(ann, true, false, ""))
                .isInstanceOf(UnprocessableEntityException.class);
        service.saveSettings(ann, false, true, " one\r\ntwo\u0000 ");

        verify(settings).save(ann, new ProfileSettings(false, true, "one\ntwo"), NOW);
        when(settings.find(ann)).thenReturn(new ProfileSettings(false, true, "one"));
        assertThat(service.ownSettings(ann).bio()).isEqualTo("one");
    }
}
