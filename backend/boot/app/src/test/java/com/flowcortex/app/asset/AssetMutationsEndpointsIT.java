package com.flowcortex.app.asset;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientResponseException;
import com.flowcortex.space.api.SessionSpaces;

/**
 * The asset write routes over HTTP with spaces on and a real login: edits, bulk actions and the Trash, with rows
 * seeded straight into the asset and entity tables. This class runs under the default
 * {@code flowcortex.trash.enabled=false}, so every delete here also proves the recording half of the switch.
 */
class AssetMutationsEndpointsIT extends AbstractAssetHttpIT {

    private static final String BASE = "/api/v1/assets";
    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");

    record ItemView(UUID id, String title, boolean favorite, List<String> tags) {
    }

    record CountsView(long all, long image, long favorite) {
    }

    record MetaView(long total, CountsView counts) {
    }

    record PageView(List<ItemView> items, MetaView meta) {
    }

    record TagView(String label, long count) {
    }

    record TagsView(List<TagView> tags) {
    }

    record GroupView(String key, long count) {
    }

    record GroupPageView(List<GroupView> groups) {
    }

    record RunResultView(UUID runId, long count) {
    }

    record RunResultsView(List<RunResultView> results) {
    }

    record UsageEntryView(long count, long bytes) {
    }

    record ByKindView(UsageEntryView image) {
    }

    record UsageView(UsageEntryView total, ByKindView byKind) {
    }

    record EntityRef(UUID id, String handle, String name) {
    }

    record EntitiesView(List<EntityRef> entities) {
    }

    record InUseProblem(int status, String detail, String code, EntitiesView usage) {
    }

    record SkipView(UUID id, String reason, EntitiesView usage) {
    }

    record BulkView(List<UUID> succeeded, List<SkipView> skipped) {
    }

    /** A signed-in member: the seeding handle of the base class and a token of its own for the write calls. */
    private record Actor(Member member, UUID space, String token) {

        UUID id() {
            return member.userId();
        }
    }

    @Autowired
    private SessionSpaces spaces;

    private final List<UUID> entitiesSeeded = new ArrayList<>();
    private final List<UUID> ownersSeeded = new ArrayList<>();

    @AfterEach
    void removeEntitiesAndTrash() {
        for (UUID entity : entitiesSeeded) {
            jdbc.update("DELETE FROM space_entity WHERE id = ?", entity);
        }
        for (UUID owner : ownersSeeded) {
            jdbc.update("DELETE FROM trash_entry WHERE owner_id = ? AND item_type = 'asset'", owner);
        }
    }

    private Actor actor(String prefix) {
        Member member = member(prefix);
        UUID space = spaces.sessionSpace(member.userId()).spaceId();
        String email = userService.getUser(member.userId(), member.userId()).email();
        ownersSeeded.add(member.userId());
        return new Actor(member, space, login(email, "password123"));
    }

    @Test
    void patchRenamesFavouritesAndReplacesTags() {
        Actor a = actor("mut-patch");
        UUID clip = a.member().upload("image", "Clip 1", T0);

        ResponseEntity<ItemView> patched = patch(a, clip,
                Map.of("title", "  Áo   thun  ", "favorite", true, "tags", List.of("Mùa hè", "Sale")),
                ItemView.class);

        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patched.getBody().title()).isEqualTo("Áo thun");
        assertThat(patched.getBody().favorite()).isTrue();
        assertThat(patched.getBody().tags()).containsExactly("Mùa hè", "Sale");
        PageView found = a.member().get("?q=ao thun&favorite=true&tag=sale", PageView.class).getBody();
        assertThat(found.items()).extracting(ItemView::id).containsExactly(clip);
    }

    @Test
    void patchKeepsTagsInRequestOrder() {
        Actor a = actor("mut-order");
        UUID clip = a.member().upload("image", "Clip 1", T0);

        ItemView patched = patch(a, clip, Map.of("tags", List.of("Zeta", "Alpha", "Mid")), ItemView.class).getBody();

        assertThat(patched.tags()).containsExactly("Zeta", "Alpha", "Mid");
    }

    @Test
    void patchOfOneFieldKeepsTheOthers() {
        Actor a = actor("mut-one");
        UUID clip = a.member().upload("image", "Clip 1", T0);
        tag(a, clip, "Sale");

        ItemView patched = patch(a, clip, Map.of("favorite", false), ItemView.class).getBody();

        assertThat(patched.title()).isEqualTo("Clip 1");
        assertThat(patched.tags()).containsExactly("Sale");
        assertThat(patched.favorite()).isFalse();
    }

    @Test
    void patchWithAnEmptyTagListClearsTheTags() {
        Actor a = actor("mut-clear");
        UUID clip = a.member().upload("image", "Clip 1", T0);
        tag(a, clip, "Sale");

        ItemView patched = patch(a, clip, Map.of("tags", List.of()), ItemView.class).getBody();

        assertThat(patched.tags()).isEmpty();
    }

    @Test
    void patchTagTakesTheSpacesLabel() {
        Actor a = actor("mut-label");
        UUID first = a.member().upload("image", "First", T0);
        UUID second = a.member().upload("image", "Second", T0.plusSeconds(1));
        tag(a, first, "Mùa hè");

        ItemView patched = patch(a, second, Map.of("tags", List.of("mua he")), ItemView.class).getBody();

        assertThat(patched.tags()).containsExactly("Mùa hè");
        assertThat(a.member().get("/tags", TagsView.class).getBody().tags())
                .extracting(TagView::label, TagView::count).containsExactly(org.assertj.core.groups.Tuple.tuple("Mùa hè", 2L));
    }

    @Test
    void patchTagsFoldingAlikeAreKeptOnceFirstWins() {
        Actor a = actor("mut-fold");
        UUID clip = a.member().upload("image", "Clip 1", T0);

        ResponseEntity<ItemView> patched = patch(a, clip, Map.of("tags", List.of("Mùa hè", "mua he")), ItemView.class);

        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patched.getBody().tags()).containsExactly("Mùa hè");
    }

    @Test
    void patchOf21FoldedKeysIs400And20Pass() {
        Actor a = actor("mut-limit");
        UUID clip = a.member().upload("image", "Clip 1", T0);
        tag(a, clip, "Keep");

        ResponseEntity<ProblemView> refused = patch(a, clip, Map.of("tags", labels(21)), ProblemView.class);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(refused.getBody().errors()).containsKey("tags");
        assertThat(tagsOf(a, clip)).containsExactly("Keep");

        List<String> foldingTo20 = new ArrayList<>(labels(20));
        foldingTo20.add("TAG 0");
        ResponseEntity<ItemView> accepted = patch(a, clip, Map.of("tags", foldingTo20), ItemView.class);
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accepted.getBody().tags()).hasSize(20);
    }

    @Test
    void patchOfTrashedOrForeignAssetIs404LikeUnknown() {
        Actor a = actor("mut-404-a");
        Actor b = actor("mut-404-b");
        UUID foreign = b.member().upload("image", "Theirs", T0);
        UUID trashed = a.member().upload("image", "Binned", T0);
        assertThat(delete(a, trashed, "", String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        Map<String, Object> body = Map.of("title", "Taken");

        ResponseEntity<ProblemView> unknown = patch(a, UUID.randomUUID(), body, ProblemView.class);
        ResponseEntity<ProblemView> malformed = send(HttpMethod.PATCH, BASE + "/not-a-uuid", a.token(), body,
                ProblemView.class);

        for (UUID id : List.of(foreign, trashed)) {
            ResponseEntity<ProblemView> refused = patch(a, id, body, ProblemView.class);
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(refused.getBody().detail()).isEqualTo(unknown.getBody().detail());
        }
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(titleOf(foreign)).isEqualTo("Theirs");
        assertThat(titleOf(trashed)).isEqualTo("Binned");
    }

    @Test
    void concurrentTagReplacementsLeaveOneList() throws Exception {
        Actor a = actor("mut-race");
        UUID clip = a.member().upload("image", "Clip 1", T0);
        List<String> first = List.of("A", "B");
        List<String> second = List.of("C");

        List<ResponseEntity<String>> answers = race(
                () -> patch(a, clip, Map.of("tags", first), String.class),
                () -> patch(a, clip, Map.of("tags", second), String.class));

        assertThat(answers).extracting(ResponseEntity::getStatusCode).containsOnly(HttpStatus.OK);
        assertThat(tagsOf(a, clip)).isIn(first, second);
    }

    @Test
    void bulkFavouriteSkipsForeignAndRepeats() {
        Actor a = actor("mut-fav-a");
        Actor b = actor("mut-fav-b");
        UUID a1 = a.member().upload("image", "A1", T0);
        UUID a2 = a.member().upload("image", "A2", T0.plusSeconds(1));
        UUID b1 = b.member().upload("image", "B1", T0);

        BulkView answer = bulk(a, Map.of("ids", List.of(a1, b1, a2, a1), "action", "favorite"));

        assertThat(answer.succeeded()).containsExactly(a1, a2);
        assertThat(answer.skipped()).extracting(SkipView::id, SkipView::reason)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(b1, "notFound"));
        assertThat(favourite(a1)).isTrue();
        assertThat(favourite(a2)).isTrue();
        assertThat(favourite(b1)).isFalse();

        BulkView undone = bulk(a, Map.of("ids", List.of(a1), "action", "unfavorite"));
        assertThat(undone.succeeded()).containsExactly(a1);
        assertThat(favourite(a1)).isFalse();
    }

    @Test
    void bulkTagHonoursLimitAndExistingKey() {
        Actor a = actor("mut-tag");
        UUID a1 = a.member().upload("image", "A1", T0);
        UUID a2 = a.member().upload("image", "A2", T0.plusSeconds(1));
        UUID a3 = a.member().upload("image", "A3", T0.plusSeconds(2));
        labels(20).forEach(label -> tag(a, a1, label));
        tag(a, a2, "Sale");

        BulkView answer = bulk(a, Map.of("ids", List.of(a1, a2, a3), "action", "tag", "tag", "sale"));

        assertThat(answer.succeeded()).containsExactly(a2, a3);
        assertThat(answer.skipped()).extracting(SkipView::id, SkipView::reason)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(a1, "tagLimit"));
        assertThat(tagsOf(a, a3)).containsExactly("Sale");
        assertThat(tagsOf(a, a2)).containsExactly("Sale");
        assertThat(tagsOf(a, a1)).hasSize(20).doesNotContain("sale");
    }

    @Test
    void bulkTagOfAnAssetAtTheLimitThatHasTheKeySucceeds() {
        Actor a = actor("mut-tag-key");
        UUID a1 = a.member().upload("image", "A1", T0);
        labels(19).forEach(label -> tag(a, a1, label));
        tag(a, a1, "Sale");

        BulkView answer = bulk(a, Map.of("ids", List.of(a1), "action", "tag", "tag", "SALE"));

        assertThat(answer.succeeded()).containsExactly(a1);
        assertThat(tagsOf(a, a1)).hasSize(20).contains("Sale");
    }

    @Test
    void bulkUntagAbsentKeySucceeds() {
        Actor a = actor("mut-untag");
        UUID a1 = a.member().upload("image", "A1", T0);
        UUID a2 = a.member().upload("image", "A2", T0.plusSeconds(1));
        tag(a, a2, "Sale");
        tag(a, a2, "Other");

        BulkView answer = bulk(a, Map.of("ids", List.of(a1, a2), "action", "untag", "tag", "sale"));

        assertThat(answer.succeeded()).containsExactly(a1, a2);
        assertThat(tagsOf(a, a1)).isEmpty();
        assertThat(tagsOf(a, a2)).containsExactly("Other");
    }

    @Test
    void deleteRecordsTheAssetInTheTrash() {
        Actor a = actor("mut-del");
        UUID clip = a.member().upload("image", "Áo thun · Product video", T0);

        ResponseEntity<String> deleted = delete(a, clip, "", String.class);

        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        Map<String, Object> entry = jdbc.queryForMap(
                "SELECT * FROM trash_entry WHERE item_type = 'asset' AND item_id = ?", clip.toString());
        assertThat(entry).containsEntry("owner_id", a.id()).containsEntry("deleted_by", a.id())
                .containsEntry("name", "Áo thun · Product video")
                .containsEntry("location_code", "trash.location.assets");
        assertThat(jdbc.queryForObject("SELECT deleted_by FROM space_asset WHERE id = ?", UUID.class, clip))
                .isEqualTo(a.id());
    }

    @Test
    void deleteTwiceIs404AndOneEntry() {
        Actor a = actor("mut-twice");
        UUID clip = a.member().upload("image", "Clip 1", T0);

        assertThat(delete(a, clip, "", String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        ResponseEntity<ProblemView> again = delete(a, clip, "", ProblemView.class);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(trashEntries(clip)).isEqualTo(1);
    }

    @Test
    void deleteWhileTrashSwitchOffStillRecords() {
        Actor a = actor("mut-off");
        UUID clip = a.member().upload("image", "Clip 1", T0);

        assertThat(delete(a, clip, "", String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(trashEntries(clip)).isEqualTo(1);
        assertThat(a.member().get("", PageView.class).getBody().items()).isEmpty();
    }

    @Test
    void deleteWithMalformedForceIs400AndTheAssetStaysLive() {
        Actor a = actor("mut-force");
        UUID clip = a.member().upload("image", "Clip 1", T0);

        ResponseEntity<ProblemView> refused = delete(a, clip, "?force=yes", ProblemView.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(refused.getBody().errors()).containsKey("force");
        assertThat(deletedAt(clip)).isNull();
        assertThat(delete(a, clip, "?force=false", String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void entityPartIs409WithEntitiesAndForceTrashes() {
        Actor a = actor("mut-use");
        UUID logo = a.member().upload("image", "logo.png", T0);
        UUID brand = entity(a, "brand", "nodi", "Nodi", false);
        part(brand, logo, "logo");

        ResponseEntity<InUseProblem> refused = delete(a, logo, "", InUseProblem.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(refused.getBody().code()).isEqualTo("asset.inUse");
        assertThat(refused.getBody().usage().entities()).containsExactly(new EntityRef(brand, "nodi", "Nodi"));
        assertThat(deletedAt(logo)).isNull();
        assertThat(trashEntries(logo)).isZero();

        ResponseEntity<String> forced = delete(a, logo, "?force=true", String.class);

        assertThat(forced.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(deletedAt(logo)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM space_entity_part WHERE entity_id = ?", Long.class, brand))
                .isEqualTo(1L);
    }

    @Test
    void bulkTrashSkipsInUseWithUsage() {
        Actor a = actor("mut-bulk-use");
        UUID logo = a.member().upload("image", "logo.png", T0);
        UUID other = a.member().upload("image", "other.png", T0.plusSeconds(1));
        UUID brand = entity(a, "brand", "nodi", "Nodi", true);
        part(brand, logo, "logo");

        BulkView answer = bulk(a, Map.of("ids", List.of(logo, other), "action", "trash"));

        assertThat(answer.succeeded()).containsExactly(other);
        assertThat(answer.skipped()).hasSize(1);
        assertThat(answer.skipped().get(0).id()).isEqualTo(logo);
        assertThat(answer.skipped().get(0).reason()).isEqualTo("inUse");
        assertThat(answer.skipped().get(0).usage().entities()).containsExactly(new EntityRef(brand, "nodi", "Nodi"));
        assertThat(trashEntries(other)).isEqualTo(1);
        assertThat(trashEntries(logo)).isZero();

        BulkView forced = bulk(a, Map.of("ids", List.of(logo), "action", "trash", "force", true));
        assertThat(forced.succeeded()).containsExactly(logo);
        assertThat(trashEntries(logo)).isEqualTo(1);
    }

    @Test
    void bulkTrashRecordsEachAsset() {
        Actor a = actor("mut-bulk-trash");
        UUID a1 = a.member().upload("image", "A1", T0);
        UUID a2 = a.member().upload("image", "A2", T0.plusSeconds(1));

        BulkView answer = bulk(a, Map.of("ids", List.of(a1, a2, UUID.randomUUID()), "action", "trash"));

        assertThat(answer.succeeded()).containsExactly(a1, a2);
        assertThat(answer.skipped()).extracting(SkipView::reason).containsExactly("notFound");
        assertThat(trashEntries(a1)).isEqualTo(1);
        assertThat(trashEntries(a2)).isEqualTo(1);
    }

    @Test
    void concurrentDeletesTrashOnce() throws Exception {
        Actor a = actor("mut-race-del");
        UUID clip = a.member().upload("image", "Clip 1", T0);

        List<ResponseEntity<String>> answers = race(
                () -> delete(a, clip, "", String.class),
                () -> delete(a, clip, "", String.class));

        assertThat(answers).extracting(ResponseEntity::getStatusCode)
                .containsExactlyInAnyOrder(HttpStatus.NO_CONTENT, HttpStatus.NOT_FOUND);
        assertThat(trashEntries(clip)).isEqualTo(1);
    }

    @Test
    void trashedAssetLeavesEveryLibraryRead() {
        Actor a = actor("mut-leave");
        UUID run = UUID.randomUUID();
        UUID sale = a.member().output("image", "Sale shot", run, T0);
        a.member().output("image", "Plain 1", run, T0.plusSeconds(1));
        a.member().output("image", "Plain 2", run, T0.plusSeconds(2));
        tag(a, sale, "Sale");
        UUID brand = entity(a, "brand", "nodi", "Nodi", false);
        part(brand, sale, "logo");

        assertThat(delete(a, sale, "?force=true", String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        PageView page = a.member().get("", PageView.class).getBody();
        assertThat(page.items()).hasSize(2).extracting(ItemView::id).doesNotContain(sale);
        assertThat(page.meta().total()).isEqualTo(2L);
        assertThat(page.meta().counts().image()).isEqualTo(2L);
        assertThat(a.member().get("/tags", TagsView.class).getBody().tags()).isEmpty();
        assertThat(a.member().get("?tag=sale", PageView.class).getBody().items()).isEmpty();
        assertThat(a.member().get("/groups?groupBy=day", GroupPageView.class).getBody().groups())
                .extracting(GroupView::count).containsExactly(2L);
        assertThat(a.member().get("/run-results?runId=" + run, RunResultsView.class).getBody().results())
                .extracting(RunResultView::count).containsExactly(2L);
        for (String path : List.of("/" + sale, "/" + sale + "/download-url", "/" + sale + "/view-url")) {
            assertThat(a.member().get(path, ProblemView.class).getStatusCode()).as(path).isEqualTo(HttpStatus.NOT_FOUND);
        }
        UsageView usage = a.member().get("/usage", UsageView.class).getBody();
        assertThat(usage.total().count()).isEqualTo(3L);
        assertThat(usage.byKind().image().count()).isEqualTo(3L);
    }

    @Test
    void entityCannotTakeATrashedAsset() {
        Actor a = actor("mut-entity");
        UUID image = a.member().upload("image", "logo.png", T0);
        assertThat(delete(a, image, "", String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<ProblemView> refused = send(HttpMethod.POST, "/api/v1/entities", a.token(),
                Map.of("kind", "brand", "name", "Nodi " + UUID.randomUUID(),
                        "parts", List.of(Map.of("assetId", image, "role", "logo"))), ProblemView.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(refused.getBody().errors()).containsKey("parts");
    }

    @Test
    void writesWithoutTokenAre401() {
        Actor a = actor("mut-401");
        UUID clip = a.member().upload("image", "Clip 1", T0);

        assertThat(send(HttpMethod.PATCH, BASE + "/" + clip, null, Map.of("title", "X"), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(send(HttpMethod.DELETE, BASE + "/" + clip, null, null, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(send(HttpMethod.POST, BASE + "/bulk", null, Map.of("ids", List.of(clip), "action", "trash"),
                String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(titleOf(clip)).isEqualTo("Clip 1");
        assertThat(deletedAt(clip)).isNull();
    }

    @Test
    void bodyOwnerFieldsAreIgnored() {
        Actor a = actor("mut-owner-a");
        Actor b = actor("mut-owner-b");
        UUID mine = a.member().upload("image", "Mine", T0);
        UUID theirs = b.member().upload("image", "Theirs", T0);

        ResponseEntity<ItemView> patched = patch(a, mine,
                Map.of("title", "X", "spaceId", b.space(), "ownerId", b.id()), ItemView.class);

        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(titleOf(mine)).isEqualTo("X");
        assertThat(titleOf(theirs)).isEqualTo("Theirs");
        assertThat(jdbc.queryForObject("SELECT space_id FROM space_asset WHERE id = ?", UUID.class, mine))
                .isEqualTo(a.space());
    }

    @Test
    void invalidBodiesAre400NamingTheField() {
        Actor a = actor("mut-invalid");
        UUID clip = a.member().upload("image", "Clip 1", T0);
        tag(a, clip, "Keep");
        String long201 = "x".repeat(201);
        String long41 = "y".repeat(41);

        Map<String, Object> patchBodies = new java.util.LinkedHashMap<>();
        patchBodies.put("title", Map.of("title", "   "));
        patchBodies.put("title", Map.of("title", long201));
        for (Map.Entry<Map<String, Object>, String> row : List.<Map.Entry<Map<String, Object>, String>>of(
                Map.entry(Map.of("title", "   "), "title"),
                Map.entry(Map.of("title", long201), "title"),
                Map.entry(Map.of("title", 5), "title"),
                Map.entry(Map.of("favorite", "yes"), "favorite"),
                Map.entry(Map.of("tags", "Sale"), "tags"),
                Map.entry(Map.of("tags", List.of(1)), "tags"),
                Map.entry(Map.of("tags", List.of("ok", long41)), "tags"),
                Map.entry(Map.of("tags", List.of(" ")), "tags"))) {
            ResponseEntity<ProblemView> refused = patch(a, clip, row.getKey(), ProblemView.class);
            assertThat(refused.getStatusCode()).as(row.getKey().toString()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(refused.getBody().errors()).as(row.getKey().toString()).containsOnlyKeys(row.getValue());
        }
        java.util.Map<String, Object> nullTitle = new java.util.HashMap<>();
        nullTitle.put("title", null);
        assertThat(patch(a, clip, nullTitle, ProblemView.class).getBody().errors()).containsOnlyKeys("title");
        for (String raw : List.of("not json", "[]", "\"text\"", "null")) {
            ResponseEntity<ProblemView> refused = sendRaw(HttpMethod.PATCH, BASE + "/" + clip, raw);
            assertThat(refused.getStatusCode()).as(raw).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(refused.getBody().errors()).as(raw).containsOnlyKeys("body");
        }
        assertThat(titleOf(clip)).isEqualTo("Clip 1");
        assertThat(favourite(clip)).isFalse();
        assertThat(tagsOf(a, clip)).containsExactly("Keep");

        List<Object> ids201 = new ArrayList<>(IntStream.range(0, 201).mapToObj(i -> UUID.randomUUID()).toList());
        Map<String, Object> noIds = Map.of("action", "trash");
        List<Map.Entry<Map<String, Object>, String>> bulkBodies = List.of(
                Map.entry(noIds, "ids"),
                Map.entry(Map.of("ids", List.of(), "action", "trash"), "ids"),
                Map.entry(Map.of("ids", ids201, "action", "trash"), "ids"),
                Map.entry(Map.of("ids", "x", "action", "trash"), "ids"),
                Map.entry(Map.of("ids", List.of("not-a-uuid"), "action", "trash"), "ids"),
                Map.entry(Map.of("ids", List.of(clip)), "action"),
                Map.entry(Map.of("ids", List.of(clip), "action", "archive"), "action"),
                Map.entry(Map.of("ids", List.of(clip), "action", "tag"), "tag"),
                Map.entry(Map.of("ids", List.of(clip), "action", "untag", "tag", long41), "tag"),
                Map.entry(Map.of("ids", List.of(clip), "action", "trash", "force", "yes"), "force"));
        for (Map.Entry<Map<String, Object>, String> row : bulkBodies) {
            ResponseEntity<ProblemView> refused = send(HttpMethod.POST, BASE + "/bulk", a.token(), row.getKey(),
                    ProblemView.class);
            assertThat(refused.getStatusCode()).as(row.getKey().keySet().toString()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(refused.getBody().errors()).containsOnlyKeys(row.getValue());
        }
        assertThat(sendRaw(HttpMethod.POST, BASE + "/bulk", "not json").getBody().errors()).containsOnlyKeys("body");
        assertThat(deletedAt(clip)).isNull();

        List<Object> ids200 = new ArrayList<>(ids201.subList(0, 200));
        assertThat(send(HttpMethod.POST, BASE + "/bulk", a.token(), Map.of("ids", ids200, "action", "favorite"),
                BulkView.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patch(a, clip, Map.of("title", "x".repeat(200)), ItemView.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void renameLogsNoMemberContent() {
        Actor a = actor("mut-log");
        UUID clip = a.member().upload("image", "Clip 1", T0);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        lines.start();
        root.addAppender(lines);
        try {
            patch(a, clip, Map.of("title", "Bí mật", "tags", List.of("Thẻ riêng")), ItemView.class);
            delete(a, clip, "", String.class);
            bulk(a, Map.of("ids", List.of(clip), "action", "tag", "tag", "Thẻ riêng"));

            assertThat(lines.list).extracting(ILoggingEvent::getFormattedMessage)
                    .noneMatch(line -> line.contains("Bí mật") || line.contains("Thẻ riêng"));
            assertThat(lines.list).extracting(ILoggingEvent::getFormattedMessage)
                    .anyMatch(line -> line.contains(clip.toString()));
        } finally {
            root.detachAppender(lines);
        }
    }

    private <T> ResponseEntity<T> patch(Actor actor, UUID id, Object body, Class<T> type) {
        return send(HttpMethod.PATCH, BASE + "/" + id, actor.token(), body, type);
    }

    private <T> ResponseEntity<T> delete(Actor actor, UUID id, String query, Class<T> type) {
        return send(HttpMethod.DELETE, BASE + "/" + id + query, actor.token(), null, type);
    }

    private BulkView bulk(Actor actor, Object body) {
        ResponseEntity<BulkView> answer = send(HttpMethod.POST, BASE + "/bulk", actor.token(), body, BulkView.class);
        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
        return answer.getBody();
    }

    private <T> ResponseEntity<T> send(HttpMethod method, String path, String token, Object body, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), type);
    }

    /** Sends text as the JSON body, whatever it holds, so an unreadable or non-object body reaches the route. */
    private ResponseEntity<ProblemView> sendRaw(HttpMethod method, String path, String text) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(tokenOfLastActor());
        return restTemplate.exchange(path, method, new HttpEntity<>(text, headers), ProblemView.class);
    }

    private String lastToken;

    private String tokenOfLastActor() {
        return lastToken;
    }

    private void tag(Actor actor, UUID asset, String label) {
        jdbc.update("INSERT INTO space_asset_tag (asset_id, space_id, label, created_at) VALUES (?, ?, ?, ?)", asset,
                actor.space(), label, Timestamp.from(T0));
    }

    private List<String> tagsOf(Actor actor, UUID asset) {
        return jdbc.queryForList("SELECT label FROM space_asset_tag WHERE asset_id = ? ORDER BY created_at, tag_key",
                String.class, asset);
    }

    private String titleOf(UUID asset) {
        return jdbc.queryForObject("SELECT title FROM space_asset WHERE id = ?", String.class, asset);
    }

    private boolean favourite(UUID asset) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT favorite FROM space_asset WHERE id = ?", Boolean.class,
                asset));
    }

    private Timestamp deletedAt(UUID asset) {
        return jdbc.queryForObject("SELECT deleted_at FROM space_asset WHERE id = ?", Timestamp.class, asset);
    }

    private long trashEntries(UUID asset) {
        return jdbc.queryForObject("SELECT count(*) FROM trash_entry WHERE item_type = 'asset' AND item_id = ?",
                Long.class, asset.toString());
    }

    private static List<String> labels(int count) {
        return IntStream.range(0, count).mapToObj(i -> "Tag " + i).toList();
    }

    private UUID entity(Actor actor, String kind, String handle, String name, boolean trashed) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
                INSERT INTO space_entity (id, space_id, kind, handle, name, search_key, version, created_by,
                    created_at, updated_at, deleted_at, deleted_by)
                VALUES (?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?, ?)""",
                id, actor.space(), kind, handle, name, name.toLowerCase(), actor.id(), now, now,
                trashed ? now : null, trashed ? actor.id() : null);
        entitiesSeeded.add(id);
        return id;
    }

    private void part(UUID entity, UUID asset, String role) {
        jdbc.update("INSERT INTO space_entity_part (id, entity_id, asset_id, role, sort, created_at) "
                + "VALUES (?, ?, ?, ?, 0, ?)", UUID.randomUUID(), entity, asset, role, Timestamp.from(Instant.now()));
    }

    /** Runs the calls on their own threads released together, and answers their results in call order. */
    @SafeVarargs
    private static <T> List<T> race(Callable<T>... calls) throws Exception {
        CyclicBarrier start = new CyclicBarrier(calls.length);
        ExecutorService pool = Executors.newFixedThreadPool(calls.length);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> call : calls) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
