package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.application.AssetViews.GroupPage;
import com.flowcortex.asset.application.AssetViews.Item;
import com.flowcortex.asset.application.AssetViews.Page;
import com.flowcortex.asset.application.AssetViews.SpaceUsage;
import com.flowcortex.asset.application.AssetViews.Tag;
import com.flowcortex.asset.domain.AssetCursor;
import com.flowcortex.asset.domain.AssetQuery.GroupsQuery;
import com.flowcortex.asset.domain.AssetQuery.ListQuery;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.AssetRow;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.Counts;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.GroupRow;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.KindUsage;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.TagCount;
import com.flowcortex.asset.infrastructure.SpaceAssetStore;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.AssetFiles.Disposition;
import com.flowcortex.shared.web.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SpaceAssetLibraryTest {

    private static final Instant NOW = Instant.parse("2026-11-11T10:00:00.123456789Z");
    private static final Instant NOW_MICROS = Instant.parse("2026-11-11T10:00:00.123456Z");

    private final AssetLibraryQueries queries = mock(AssetLibraryQueries.class);
    private final AssetFiles files = mock(AssetFiles.class);
    private final AssetViews views = new AssetViews(files);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final SpaceAssetStore store = mock(SpaceAssetStore.class);
    private final SpaceAssetLibrary library = new SpaceAssetLibrary(queries, views, clock, store,
            new AssetLibraryProperties(1_000L));
    private final UUID spaceId = UUID.randomUUID();

    private static AssetRow row(UUID id, String kind, Instant missingAt) {
        return new AssetRow(id, kind, "Clip", "run", "image".equals(kind) ? "image/png" : "video/mp4",
                1024L, Instant.parse("2026-11-10T09:00:00Z"), UUID.randomUUID(), UUID.randomUUID(),
                "Workflow A", false, missingAt, "media-bucket", "obj/" + id);
    }

    @Test
    void listWithoutCursorOrMarkUsesClockMarkAndBuildsNextCursorWhenMoreRowsReturned() {
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        AssetRow first = row(firstId, "image", null);
        AssetRow second = row(secondId, "video", null);
        when(queries.counts(eq(spaceId), any(), eq(NOW_MICROS)))
                .thenReturn(new Counts(10, 4, 5, 1, 0, 2, 10));
        when(queries.page(eq(spaceId), any(ListQuery.class), isNull(), eq(NOW_MICROS)))
                .thenReturn(List.of(first, second));
        when(queries.tagsOf(spaceId, List.of(firstId))).thenReturn(Map.of(firstId, List.of("Hero")));
        when(files.sign(eq("media-bucket"), eq("obj/" + firstId), eq(Disposition.INLINE), any(), eq("image/png")))
                .thenReturn(new AssetFileLink("https://cdn.example/thumb", NOW.plusSeconds(60)));

        Page page = library.list(spaceId, Map.of("pageSize", List.of("1")));

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).tags()).containsExactly("Hero");
        assertThat(page.items().get(0).thumbnailUrl()).isEqualTo("https://cdn.example/thumb");
        assertThat(page.total()).isEqualTo(10);
        assertThat(page.counts().all()).isEqualTo(10);
        assertThat(page.counts().video()).isEqualTo(4);
        assertThat(page.counts().image()).isEqualTo(5);
        assertThat(page.counts().audio()).isEqualTo(1);
        assertThat(page.counts().favorite()).isEqualTo(2);
        assertThat(page.mark()).isEqualTo(NOW_MICROS);
        assertThat(page.nextCursor()).isNotNull();
    }

    @Test
    void listWithExplicitMarkAndNoNextPageReturnsNullCursor() {
        Instant explicitMark = Instant.parse("2026-11-09T08:00:00Z");
        UUID id = UUID.randomUUID();
        AssetRow asset = row(id, "video", null);
        when(queries.counts(eq(spaceId), any(), eq(explicitMark)))
                .thenReturn(new Counts(1, 1, 0, 0, 0, 0, 1));
        when(queries.page(eq(spaceId), any(ListQuery.class), isNull(), eq(explicitMark)))
                .thenReturn(List.of(asset));
        when(queries.tagsOf(spaceId, List.of(id))).thenReturn(Map.of());

        Page page = library.list(spaceId, Map.of("mark", List.of(explicitMark.toString())));

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).tags()).isEmpty();
        assertThat(page.items().get(0).thumbnailUrl()).isNull();
        assertThat(page.nextCursor()).isNull();
        assertThat(page.mark()).isEqualTo(explicitMark);
    }

    @Test
    void listWithCursorUsesCursorMark() {
        Instant cursorMark = Instant.parse("2026-11-08T07:00:00Z");
        ListQuery baseQuery = ListQuery.parse(Map.of(), NOW_MICROS);
        String token = AssetCursor.after(baseQuery, cursorMark, Instant.parse("2026-11-08T06:00:00Z"),
                UUID.randomUUID(), 500L).encode();
        when(queries.counts(eq(spaceId), any(), eq(cursorMark)))
                .thenReturn(new Counts(0, 0, 0, 0, 0, 0, 0));
        when(queries.page(eq(spaceId), any(ListQuery.class), any(AssetCursor.class), eq(cursorMark)))
                .thenReturn(List.of());
        when(queries.tagsOf(spaceId, List.of())).thenReturn(Map.of());

        Page page = library.list(spaceId, Map.of("cursor", List.of(token)));

        assertThat(page.items()).isEmpty();
        assertThat(page.mark()).isEqualTo(cursorMark);
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void groupsResolvesTitlesForWorkflowUploadAndDayGroups() {
        UUID wfId = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID a3 = UUID.randomUUID();
        Instant latest = Instant.parse("2026-11-10T10:00:00Z");
        GroupRow wfGroup = new GroupRow("workflow:" + wfId, 2, 1, latest, "My Workflow", List.of(row(a1, "video", null)));
        GroupRow uploadGroup = new GroupRow("upload", 1, 1, latest, null, List.of(row(a2, "audio", null)));
        GroupRow dayGroup = new GroupRow("day:2026-11-10", 1, 1, latest, null, List.of(row(a3, "video", null)));

        when(queries.groups(eq(spaceId), any(GroupsQuery.class), eq(NOW_MICROS)))
                .thenReturn(List.of(wfGroup, uploadGroup, dayGroup));
        when(queries.groupCount(eq(spaceId), any(GroupsQuery.class), eq(NOW_MICROS))).thenReturn(3L);
        when(queries.tagsOf(spaceId, List.of(a1, a2, a3))).thenReturn(Map.of(a1, List.of("Tag1")));

        GroupPage page = library.groups(spaceId, Map.of());

        assertThat(page.totalGroups()).isEqualTo(3L);
        assertThat(page.mark()).isEqualTo(NOW_MICROS);
        assertThat(page.groups()).hasSize(3);
        assertThat(page.groups().get(0).title()).isEqualTo("My Workflow");
        assertThat(page.groups().get(0).items().get(0).tags()).containsExactly("Tag1");
        assertThat(page.groups().get(1).title()).isNull();
        assertThat(page.groups().get(2).title()).isEqualTo("2026-11-10");
    }

    @Test
    void groupsHonorsExplicitMark() {
        Instant explicitMark = Instant.parse("2026-11-05T00:00:00Z");
        when(queries.groups(eq(spaceId), any(GroupsQuery.class), eq(explicitMark))).thenReturn(List.of());
        when(queries.groupCount(eq(spaceId), any(GroupsQuery.class), eq(explicitMark))).thenReturn(0L);
        when(queries.tagsOf(spaceId, List.of())).thenReturn(Map.of());

        GroupPage page = library.groups(spaceId, Map.of("mark", List.of(explicitMark.toString())));

        assertThat(page.mark()).isEqualTo(explicitMark);
        assertThat(page.groups()).isEmpty();
    }

    @Test
    void usageAggregatesKindsAndDefaultsMissingKindsToZero() {
        when(queries.usage(spaceId)).thenReturn(List.of(
                new KindUsage("video", 3, 3000),
                new KindUsage("image", 2, 500)));

        SpaceUsage usage = library.usage(spaceId);

        assertThat(usage.total().count()).isEqualTo(5);
        assertThat(usage.total().bytes()).isEqualTo(3500);
        assertThat(usage.video().count()).isEqualTo(3);
        assertThat(usage.video().bytes()).isEqualTo(3000);
        assertThat(usage.image().count()).isEqualTo(2);
        assertThat(usage.image().bytes()).isEqualTo(500);
        assertThat(usage.audio().count()).isEqualTo(0);
        assertThat(usage.audio().bytes()).isEqualTo(0);
        assertThat(usage.document().count()).isEqualTo(0);
    }

    @Test
    void usageReportsTheUploadStorageBesideTheKinds() {
        when(queries.usage(spaceId)).thenReturn(List.of(new KindUsage("document", 1, 40)));
        when(store.uploadedBytes(spaceId)).thenReturn(15L);

        SpaceUsage usage = library.usage(spaceId);

        assertThat(usage.document()).isEqualTo(new AssetViews.Usage(1, 40));
        assertThat(usage.uploads()).isEqualTo(new AssetViews.Uploads(15L, 1_000L));
    }

    @Test
    void tagsMapsCountsInOrder() {
        when(queries.tags(spaceId)).thenReturn(List.of(new TagCount("Sale", 5), new TagCount("Draft", 2)));

        List<Tag> tags = library.tags(spaceId);

        assertThat(tags).containsExactly(new Tag("Sale", 5), new Tag("Draft", 2));
    }

    @Test
    void oneReturnsItemForValidExistingAsset() {
        UUID id = UUID.randomUUID();
        AssetRow asset = row(id, "video", null);
        when(queries.one(spaceId, id)).thenReturn(Optional.of(asset));
        when(queries.tagsOf(spaceId, List.of(id))).thenReturn(Map.of(id, List.of("Alpha")));

        Item item = library.one(spaceId, id.toString().toUpperCase());

        assertThat(item.id()).isEqualTo(id);
        assertThat(item.tags()).containsExactly("Alpha");
        verify(queries).one(spaceId, id);
    }

    @Test
    void oneRejectsMalformedShortAndUnknownIdsAsNotFound() {
        UUID unknown = UUID.randomUUID();
        when(queries.one(spaceId, unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> library.one(spaceId, "not-a-uuid")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> library.one(spaceId, "1-1-1-1-1")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> library.one(spaceId, unknown.toString())).isInstanceOf(NotFoundException.class);
    }
}
