package com.flowcortex.community.application;

import com.flowcortex.community.infrastructure.MemberRepository;
import com.flowcortex.community.infrastructure.MemberRepository.ListedMember;
import com.flowcortex.community.infrastructure.MemberRepository.Member;
import com.flowcortex.community.infrastructure.MemberRepository.Side;
import com.flowcortex.community.infrastructure.ProfileSettingsRepository;
import com.flowcortex.community.infrastructure.ProfileSettingsRepository.ProfileSettings;
import com.flowcortex.profile.api.ProfileAvatars;
import com.flowcortex.profile.api.ProfileAvatars.Avatar;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.OwnProfiles;
import com.flowcortex.workflow.api.PublishedWorkflows;
import com.flowcortex.workflow.api.PublishedWorkflows.PublishedWorkflow;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Member pages and the choices behind them. Every read by username answers one and the same 404 for an unknown,
 * private, suspended, leaving or blocked member and for a part the member does not share. A null viewer is a visitor
 * who has not signed in.
 */
@Service
public class MemberProfileService {

    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final String EVERYONE = "everyone";
    private static final String FOLLOWERS = "followers";
    private static final String SHOW = "show";

    /** The caller's own choices; {@code username} is null until one is chosen. */
    public record OwnSettings(String username, boolean enabled, boolean openToVisitors, String bio) {
    }

    /** Counts of what this viewer could list, so they never hint at a member or workflow that is hidden. */
    public record Stats(long followers, long following, long workflows) {
    }

    /**
     * @param stats     null when the member does not show numbers
     * @param listsOpen whether the viewer may read the follower and following lists
     */
    public record ProfileView(String username, String name, String bio, YearMonth joined, boolean hasAvatar,
            boolean self, boolean following, boolean followsYou, boolean listsOpen, Stats stats) {
    }

    /** {@code open} says the viewer may open that member's page. */
    public record MemberLine(String username, String name, boolean hasAvatar, boolean open, boolean self,
            boolean following) {
    }

    private final MemberRepository members;
    private final ProfileSettingsRepository settings;
    private final OwnProfiles ownProfiles;
    private final ProfileAvatars avatars;
    private final PublishedWorkflows workflows;
    private final Clock clock;

    MemberProfileService(MemberRepository members, ProfileSettingsRepository settings, OwnProfiles ownProfiles,
            ProfileAvatars avatars, PublishedWorkflows workflows, Clock clock) {
        this.members = members;
        this.settings = settings;
        this.ownProfiles = ownProfiles;
        this.avatars = avatars;
        this.workflows = workflows;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public OwnSettings ownSettings(UUID userId) {
        return own(ownProfiles.get(userId).username(), settings.find(userId));
    }

    /**
     * Replaces the caller's choices.
     * @throws UnprocessableEntityException {@code COMMUNITY_USERNAME_REQUIRED} when switching the page on without a
     *         username, its address
     */
    @Transactional
    public OwnSettings saveSettings(UUID userId, boolean enabled, boolean openToVisitors, String bio) {
        String username = ownProfiles.get(userId).username();
        if (enabled && username == null) {
            throw new UnprocessableEntityException(new LocalizedMessage("community.profile.usernameRequired"),
                    "COMMUNITY_USERNAME_REQUIRED");
        }
        ProfileSettings saved = new ProfileSettings(enabled, openToVisitors, plainText(bio));
        settings.save(userId, saved, clock.instant());
        return own(username, saved);
    }

    @Transactional(readOnly = true)
    public ProfileView view(String username, UUID viewer) {
        Member member = require(username, viewer);
        UUID id = member.userId();
        boolean self = id.equals(viewer);
        Stats stats = self || showsStats(member) ? new Stats(members.count(Side.FOLLOWERS, id, viewer),
                members.count(Side.FOLLOWING, id, viewer), workflows.count(id)) : null;
        return new ProfileView(member.username(), member.name(), member.bio(),
                YearMonth.from(member.joinedAt().atZone(ZONE)), !avatars.present(Set.of(id)).isEmpty(), self,
                member.following(), member.followsViewer(), listsOpen(member, viewer), stats);
    }

    /** Not transactional: the caller streams the image, which must not hold a database connection. */
    public Avatar avatar(String username, UUID viewer) {
        return avatars.open(require(username, viewer).userId()).orElseThrow(MemberProfileService::notFound);
    }

    @Transactional(readOnly = true)
    public CursorPage<PublishedWorkflow> workflows(String username, UUID viewer, PageCursor cursor, int size) {
        UUID owner = require(username, viewer).userId();
        List<PublishedWorkflow> rows = workflows.of(owner, at(cursor), id(cursor), size + 1);
        return CursorPage.of(rows, size, row -> new PageCursor(row.publishedAt(), row.id()));
    }

    @Transactional(readOnly = true)
    public CursorPage<MemberLine> members(Side side, String username, UUID viewer, PageCursor cursor, int size) {
        Member member = require(username, viewer);
        if (!listsOpen(member, viewer)) {
            throw notFound();
        }
        CursorPage<ListedMember> page = CursorPage.of(
                members.list(side, member.userId(), viewer, at(cursor), id(cursor), size + 1), size,
                row -> new PageCursor(row.followedAt(), row.followId()));
        Set<UUID> withAvatar = avatars.present(page.items().stream().filter(ListedMember::open)
                .map(ListedMember::userId).collect(Collectors.toSet()));
        return page.map(row -> new MemberLine(row.username(), row.name(), withAvatar.contains(row.userId()),
                row.open(), row.userId().equals(viewer), row.following()));
    }

    static NotFoundException notFound() {
        return new NotFoundException(new LocalizedMessage("community.member.notFound"));
    }

    static Instant at(PageCursor cursor) {
        return cursor == null ? null : cursor.at();
    }

    static UUID id(PageCursor cursor) {
        return cursor == null ? null : cursor.id();
    }

    private Member require(String username, UUID viewer) {
        return members.findVisible(username, viewer).orElseThrow(MemberProfileService::notFound);
    }

    private static boolean showsStats(Member member) {
        return SHOW.equals(member.statsPrivacy());
    }

    /** Closed with the numbers too: whoever pages through a list has counted it. */
    private static boolean listsOpen(Member member, UUID viewer) {
        if (member.userId().equals(viewer)) {
            return true;
        }
        return showsStats(member) && (EVERYONE.equals(member.activityPrivacy())
                || FOLLOWERS.equals(member.activityPrivacy()) && member.liveFollower());
    }

    private static OwnSettings own(String username, ProfileSettings saved) {
        return new OwnSettings(username, saved.enabled(), saved.openToVisitors(), saved.bio());
    }

    /** Line breaks stay; other control characters go, a NUL among them, which Postgres refuses to store. */
    private static String plainText(String bio) {
        return bio.replaceAll("[\\p{Cntrl}&&[^\\n]]", "").strip();
    }
}
