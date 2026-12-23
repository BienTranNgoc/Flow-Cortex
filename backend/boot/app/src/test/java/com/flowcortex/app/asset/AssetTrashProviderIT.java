package com.flowcortex.app.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.flowcortex.app.trash.TrashTestProviders;
import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.asset.application.AssetFileReleaseRequested;
import com.flowcortex.asset.infrastructure.AssetTrashStore;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.media.api.RegistrableMedia;
import com.flowcortex.space.api.SessionSpaces;
import com.flowcortex.trash.api.TrashBin;
import com.flowcortex.trash.api.TrashItemRef;
import com.flowcortex.trash.api.TrashProvider;
import com.flowcortex.trash.api.TrashRecord;
import com.flowcortex.trash.application.TrashProviders;
import com.flowcortex.trash.application.TrashPurgeSweep;
import com.flowcortex.user.api.UserView;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * The {@code asset} Trash type through {@code /api/v1/trash} and the expiry sweep, with the switch on, against a real
 * Postgres and object store. Trashed rows are seeded straight into {@code space_asset} and {@code trash_entry};
 * the object store's retag is stubbed on the {@link RegistrableMedia} spy, every read is real.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"flowcortex.spaces.enabled=true", "flowcortex.trash.enabled=true"})
@AutoConfigureTestRestTemplate
@Import(TrashTestProviders.class)
class AssetTrashProviderIT extends AbstractWorkflowHttpIT {

    private static final String TRASH = "/api/v1/trash";
    private static final String LOCATION = "trash.location.assets";
    private static final String IN_USE_EN = "This asset is still part of an entity, so it cannot be deleted for good "
            + "yet. It stays in the Trash.";
    private static final String REGISTERING_EN = "This asset is still being saved. Try again in a few minutes.";

    record Ref(String type, String id) {
    }

    record ItemsRequest(List<Ref> items) {
    }

    record Skipped(String type, String id, String reason, String message) {
    }

    record BulkView(List<Ref> succeeded, List<Skipped> skipped) {
    }

    record TrashItemView(String type, String id, String name, String location) {
    }

    record TrashPageView(List<TrashItemView> items, Map<String, Long> counts) {
    }

    record AssetItemView(UUID id, String title, boolean favorite, List<String> tags) {
    }

    record AssetPageView(List<AssetItemView> items) {
    }

    record ProblemView(int status, String detail) {
    }

    /** An account with its space and token. */
    private record Member(UserView user, UUID space, String token) {

        UUID id() {
            return user.id();
        }
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SessionSpaces sessionSpaces;

    @Autowired
    private TrashBin bin;

    @Autowired
    private TrashProviders providers;

    @Autowired
    private TrashPurgeSweep sweep;

    @Autowired
    private FailedEventPublications failedPublications;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TrashTestProviders.SettableClock clock;

    @Autowired
    private TrashTestProviders.ScriptedProvider demoProvider;

    @MockitoSpyBean
    private RegistrableMedia media;

    @MockitoSpyBean
    private AssetTrashStore trashStore;

    private final List<UUID> owners = new ArrayList<>();
    private final List<UUID> entities = new ArrayList<>();
    private TransactionTemplate transaction;
    private Member owner;
    private Member other;

    @BeforeEach
    void setUp() {
        transaction = new TransactionTemplate(transactionManager);
        clock.set(Instant.now());
        jdbc.update("DELETE FROM trash_entry");
        demoProvider.reset();
        doNothing().when(media).releaseRunInput(any(), any());
        owner = member("trash-asset");
        other = member("trash-asset-other");
    }

    @AfterEach
    void clean() {
        entities.forEach(id -> jdbc.update("DELETE FROM space_entity WHERE id = ?", id));
        entities.clear();
        for (UUID id : owners) {
            jdbc.update("DELETE FROM space_asset WHERE owner_id = ?", id);
            jdbc.update("DELETE FROM space_asset_registration WHERE owner_id = ?", id);
        }
        owners.clear();
        jdbc.update("DELETE FROM trash_entry");
        jdbc.update("DELETE FROM event_publication WHERE event_type LIKE '%AssetFileReleaseRequested'");
        demoProvider.reset();
    }

    @Test
    void trashedAssetIsListedInTheTrash() {
        UUID asset = trashedAsset(owner, "upload", "Áo thun · Product video");
        entryRow(owner, asset, "Áo thun · Product video");

        TrashPageView english = list(owner, "en", TRASH + "?type=asset");
        TrashPageView vietnamese = list(owner, "vi", TRASH + "?type=asset");

        assertThat(english.items()).containsExactly(
                new TrashItemView("asset", asset.toString(), "Áo thun · Product video", "Assets"));
        assertThat(vietnamese.items().getFirst().location()).isEqualTo("Tài sản");
    }

    @Test
    void entryRecordedWhileSwitchOffIsListed() {
        UUID asset = trashedAsset(owner, "run", "Clip 1");
        record(owner, asset, "Clip 1");

        TrashPageView page = list(owner, "en", TRASH);

        assertThat(page.items()).extracting(TrashItemView::id).containsExactly(asset.toString());
        assertThat(page.counts()).containsEntry("asset", 1L).containsEntry("all", 1L);
    }

    @Test
    void restoreBringsBackTitleTagsAndFavourite() {
        UUID asset = trashedAsset(owner, "run", "Clip 1");
        jdbc.update("UPDATE space_asset SET favorite = true WHERE id = ?", asset);
        tag(asset, owner, "Sale");
        record(owner, asset, "Clip 1");

        ResponseEntity<BulkView> response = post(TRASH + "/restore", owner, List.of(ref(asset)), BulkView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().succeeded()).containsExactly(ref(asset));
        assertThat(entryCount(asset)).isZero();
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NULL AND deleted_by IS NULL FROM space_asset "
                + "WHERE id = ?", Boolean.class, asset)).isTrue();
        AssetItemView item = library(owner).items().stream().filter(i -> i.id().equals(asset)).findFirst()
                .orElseThrow();
        assertThat(item.title()).isEqualTo("Clip 1");
        assertThat(item.favorite()).isTrue();
        assertThat(item.tags()).containsExactly("Sale");
    }

    @Test
    void restoreOfMissingRowIsGone404() {
        UUID asset = UUID.randomUUID();
        entryRow(owner, asset, "Đã mất");

        ResponseEntity<ProblemView> response = post(TRASH + "/restore", owner, List.of(ref(asset)),
                ProblemView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().detail()).isEqualTo("This item is not in your Trash");
        assertThat(entryCount(asset)).isZero();
    }

    @Test
    void anEntryWithAMalformedAssetIdIsGone() {
        entryRow(owner, "not-a-uuid", "Lạ");

        ResponseEntity<ProblemView> restore = post(TRASH + "/restore", owner, List.of(new Ref("asset", "not-a-uuid")),
                ProblemView.class);
        entryRow(owner, "also-bad", "Lạ");
        ResponseEntity<BulkView> purge = post(TRASH + "/purge", owner, List.of(new Ref("asset", "also-bad")),
                BulkView.class);

        assertThat(restore.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(purge.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(purge.getBody().succeeded()).containsExactly(new Ref("asset", "also-bad"));
    }

    @Test
    void anotherOwnersEntryIsNotTouched() {
        UUID theirs = trashedAsset(other, "run", "Của người khác");
        entryRow(owner, theirs, "Của người khác");

        ResponseEntity<ProblemView> restore = post(TRASH + "/restore", owner, List.of(ref(theirs)),
                ProblemView.class);
        entryRow(owner, theirs, "Của người khác");
        ResponseEntity<BulkView> purge = post(TRASH + "/purge", owner, List.of(ref(theirs)), BulkView.class);

        assertThat(restore.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(purge.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM space_asset WHERE id = ?", Boolean.class,
                theirs)).isTrue();
    }

    @Test
    void assetsArePurgedAfterLowerRanks() {
        UUID asset = trashedAsset(owner, "run", "Clip 1");
        record(owner, asset, "Clip 1");
        demoProvider.trash("d1", owner.id());
        bin.getClass();
        transaction.executeWithoutResult(status -> bin.record(
                new TrashRecord("demo", "d1", owner.id(), owner.id(), "Bản nháp", TrashTestProviders.LOCATION)));
        List<List<String>> demoCallsWhenAssetWasLocked = new CopyOnWriteArrayList<>();
        doAnswer(call -> {
            demoCallsWhenAssetWasLocked.add(demoProvider.calls());
            return call.callRealMethod();
        }).when(trashStore).lockTrashed(any(), any());

        ResponseEntity<BulkView> response = post(TRASH + "/purge", owner,
                List.of(ref(asset), new Ref("demo", "d1")), BulkView.class);

        assertThat(response.getBody().succeeded()).containsExactly(ref(asset), new Ref("demo", "d1"));
        assertThat(demoCallsWhenAssetWasLocked).containsExactly(List.of("purge:d1"));
    }

    @Test
    void purgeDeletesRowAndTagsAndKeepsTheFile() {
        UUID run = UUID.randomUUID();
        String key = "runs/" + run + "/steps/1/out.mp4";
        putObject(key);
        UUID asset = trashedAsset(owner, "run", "Clip 1", run, key);
        tag(asset, owner, "Sale");
        record(owner, asset, "Clip 1");

        ResponseEntity<BulkView> response = post(TRASH + "/purge", owner, List.of(ref(asset)), BulkView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().succeeded()).containsExactly(ref(asset));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM space_asset WHERE id = ?", Long.class, asset)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM space_asset_tag WHERE asset_id = ?", Long.class, asset))
                .isZero();
        assertThat(entryCount(asset)).isZero();
        try (S3Client store = objectStore()) {
            assertThat(store.headObject(head -> head.bucket(MEDIA_BUCKET).key(key)).contentLength()).isEqualTo(3L);
        }
        verify(media, after(500).never()).releaseRunInput(any(), any());
    }

    @Test
    void purgeOfAnAssetAnEntityUsesIs409AndSweepKeepsIt() {
        UUID asset = trashedAsset(owner, "run", "logo.png");
        UUID brand = entity(owner, "nodi");
        part(brand, asset);
        recordAt(owner, asset, "logo.png", Instant.now().minus(Duration.ofDays(31)));

        ResponseEntity<ProblemView> purge = post(TRASH + "/purge", owner, List.of(ref(asset)), ProblemView.class);
        sweep.run();

        assertThat(purge.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(purge.getBody().detail()).isEqualTo(IN_USE_EN);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM space_asset WHERE id = ?", Long.class, asset)).isOne();
        assertThat(entryCount(asset)).isOne();
    }

    @Test
    void purgeWhileRegistrationPendingIsBlocked() {
        UUID run = UUID.randomUUID();
        UUID output = trashedAsset(owner, "run", "Clip 1", run, "runs/" + run + "/steps/1/out.mp4");
        UUID inputRun = UUID.randomUUID();
        UUID upload = trashedAsset(owner, "upload", "clip.mp4", inputRun, "runs/" + inputRun + "/inputs/video");
        record(owner, output, "Clip 1");
        record(owner, upload, "clip.mp4");
        registration("run_outputs", run, "pending");
        registration("run_inputs", inputRun, "pending");

        ResponseEntity<ProblemView> outputAnswer = post(TRASH + "/purge", owner, List.of(ref(output)),
                ProblemView.class);
        ResponseEntity<ProblemView> uploadAnswer = post(TRASH + "/purge", owner, List.of(ref(upload)),
                ProblemView.class);

        assertThat(outputAnswer.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(outputAnswer.getBody().detail()).isEqualTo(REGISTERING_EN);
        assertThat(uploadAnswer.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM space_asset WHERE owner_id = ?", Long.class,
                owner.id())).isEqualTo(2L);
        assertThat(entryCount(output)).isOne();

        jdbc.update("UPDATE space_asset_registration SET status = 'done' WHERE source_id IN (?, ?)", run, inputRun);
        ResponseEntity<BulkView> settled = post(TRASH + "/purge", owner, List.of(ref(output), ref(upload)),
                BulkView.class);

        assertThat(settled.getBody().succeeded()).containsExactlyInAnyOrder(ref(output), ref(upload));
    }

    @Test
    void uploadPurgeReleasesTheCopyAfterCommit() {
        UUID run = UUID.randomUUID();
        String copyKey = "runs/" + run + "/inputs/video";
        UUID upload = trashedAsset(owner, "upload", "clip.mp4", run, copyKey);
        UUID output = trashedAsset(owner, "run", "Clip 1");
        record(owner, upload, "clip.mp4");
        record(owner, output, "Clip 1");
        List<Long> rowsWhenReleased = new CopyOnWriteArrayList<>();
        doAnswer(call -> {
            rowsWhenReleased.add(jdbc.queryForObject("SELECT count(*) FROM space_asset WHERE id = ?", Long.class,
                    upload));
            return null;
        }).when(media).releaseRunInput(any(), any());

        ResponseEntity<BulkView> response = post(TRASH + "/purge", owner, List.of(ref(upload), ref(output)),
                BulkView.class);

        assertThat(response.getBody().succeeded()).containsExactlyInAnyOrder(ref(upload), ref(output));
        verify(media, timeout(10_000).times(1)).releaseRunInput(eq(MEDIA_BUCKET), eq(copyKey));
        verify(media, after(500).times(1)).releaseRunInput(any(), any());
        assertThat(rowsWhenReleased).containsExactly(0L);
    }

    @Test
    void releaseRetriesWhenTheStoreFails() {
        UUID run = UUID.randomUUID();
        String copyKey = "runs/" + run + "/inputs/video";
        UUID upload = trashedAsset(owner, "upload", "clip.mp4", run, copyKey);
        record(owner, upload, "clip.mp4");
        doThrow(new MediaStoreUnavailableException("down", new RuntimeException("boom")))
                .doNothing().when(media).releaseRunInput(any(), any());

        post(TRASH + "/purge", owner, List.of(ref(upload)), BulkView.class);

        verify(media, timeout(10_000).times(1)).releaseRunInput(eq(MEDIA_BUCKET), eq(copyKey));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(incompleteReleases()).isOne());

        failedPublications.resubmit(ResubmissionOptions.defaults()
                .withFilter(publication -> publication.getEvent() instanceof AssetFileReleaseRequested));

        verify(media, timeout(10_000).times(2)).releaseRunInput(eq(MEDIA_BUCKET), eq(copyKey));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(incompleteReleases()).isZero());
    }

    @Test
    void rolledBackPurgeReleasesNothing() {
        UUID run = UUID.randomUUID();
        UUID upload = trashedAsset(owner, "upload", "clip.mp4", run, "runs/" + run + "/inputs/video");
        tag(upload, owner, "Sale");
        TrashProvider asset = providers.find("asset").orElseThrow();

        transaction.executeWithoutResult(status -> {
            asset.purge(new TrashItemRef("asset", upload.toString(), owner.id()));
            status.setRollbackOnly();
        });

        assertThat(jdbc.queryForObject("SELECT count(*) FROM space_asset WHERE id = ?", Long.class, upload)).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM space_asset_tag WHERE asset_id = ?", Long.class, upload))
                .isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE event_type LIKE "
                + "'%AssetFileReleaseRequested'", Long.class)).isZero();
        verify(media, after(500).never()).releaseRunInput(any(), any());
    }

    @Test
    void purgeOfADirectUploadExpiresItsStoredFileAndFreesItsStorage() {
        String key = "drive/" + owner.space() + "/" + UUID.randomUUID();
        putObject(key);
        UUID asset = trashedUpload(owner, "Báo giá", key);
        record(owner, asset, "Báo giá");
        assertThat(uploadedBytes(owner)).isEqualTo(1000L);

        ResponseEntity<BulkView> response = post(TRASH + "/purge", owner, List.of(ref(asset)), BulkView.class);

        assertThat(response.getBody().succeeded()).containsExactly(ref(asset));
        assertThat(uploadedBytes(owner)).isZero();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(retention(key))
                .isEqualTo("drive-pending"));
        verify(media, after(500).never()).releaseRunInput(any(), any());
    }

    @Test
    void restoreOfADirectUploadKeepsItsFile() {
        UUID asset = trashedUpload(owner, "Báo giá", "drive/" + owner.space() + "/" + UUID.randomUUID());
        record(owner, asset, "Báo giá");

        post(TRASH + "/restore", owner, List.of(ref(asset)), BulkView.class);

        assertThat(library(owner).items()).extracting(AssetItemView::id).containsExactly(asset);
        verify(media, after(500).never()).releaseLibraryFile(any(), any());
    }

    @Test
    void releaseOfADirectUploadRetriesWhenTheStoreFails() {
        String key = "drive/" + owner.space() + "/" + UUID.randomUUID();
        UUID asset = trashedUpload(owner, "Báo giá", key);
        record(owner, asset, "Báo giá");
        doThrow(new MediaStoreUnavailableException("down", new RuntimeException("boom")))
                .doNothing().when(media).releaseLibraryFile(any(), any());

        post(TRASH + "/purge", owner, List.of(ref(asset)), BulkView.class);

        verify(media, timeout(10_000).times(1)).releaseLibraryFile(eq(MEDIA_BUCKET), eq(key));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(incompleteReleases()).isOne());

        failedPublications.resubmit(ResubmissionOptions.defaults()
                .withFilter(publication -> publication.getEvent() instanceof AssetFileReleaseRequested));

        verify(media, timeout(10_000).times(2)).releaseLibraryFile(eq(MEDIA_BUCKET), eq(key));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(incompleteReleases()).isZero());
    }

    private UUID trashedUpload(Member member, String title, String objectKey) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO space_asset (id, space_id, owner_id, media_asset_id, source, kind, title, "
                + "title_base, title_version, bucket, object_key, mime_type, bytes, created_at, deleted_at, "
                + "deleted_by) VALUES (?, ?, ?, ?, 'library', 'document', ?, ?, 1, ?, ?, 'application/pdf', 1000, "
                + "now(), now(), ?)", id, member.space(), member.id(), UUID.randomUUID(), title, title, MEDIA_BUCKET,
                objectKey, member.id());
        return id;
    }

    private long uploadedBytes(Member member) {
        return jdbc.queryForObject("SELECT COALESCE(sum(bytes), 0) FROM space_asset WHERE space_id = ? "
                + "AND source = 'library'", Long.class, member.space());
    }

    private String retention(String key) {
        try (S3Client store = objectStore()) {
            return store.getObjectTagging(o -> o.bucket(MEDIA_BUCKET).key(key)).tagSet().stream()
                    .filter(tag -> "flowcortex-retention".equals(tag.key())).map(tag -> tag.value()).findFirst()
                    .orElse(null);
        }
    }

    private Member member(String prefix) {
        UserView user = newUser(prefix);
        owners.add(user.id());
        return new Member(user, sessionSpaces.sessionSpace(user.id()).spaceId(), loginAs(user));
    }

    private UUID trashedAsset(Member member, String source, String title) {
        UUID run = UUID.randomUUID();
        return trashedAsset(member, source, title, run, "it/" + UUID.randomUUID());
    }

    private UUID trashedAsset(Member member, String source, String title, UUID run, String objectKey) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO space_asset (id, space_id, owner_id, media_asset_id, source, kind, title, "
                + "title_base, title_version, bucket, object_key, mime_type, bytes, run_id, run_step_id, created_at, "
                + "deleted_at, deleted_by) VALUES (?, ?, ?, ?, ?, 'video', ?, ?, 1, ?, ?, 'video/mp4', 1000, ?, ?, "
                + "now(), now(), ?)", id, member.space(), member.id(), UUID.randomUUID(), source, title, title,
                MEDIA_BUCKET, objectKey, run, source.equals("run") ? UUID.randomUUID() : null, member.id());
        return id;
    }

    private void tag(UUID asset, Member member, String label) {
        jdbc.update("INSERT INTO space_asset_tag (asset_id, space_id, label, created_at) VALUES (?, ?, ?, now())",
                asset, member.space(), label);
    }

    private void registration(String sourceType, UUID run, String status) {
        jdbc.update("INSERT INTO space_asset_registration (id, source_type, source_id, owner_id, status, "
                + "created_at, updated_at) VALUES (?, ?, ?, ?, ?, now(), now())", UUID.randomUUID(), sourceType, run,
                owner.id(), status);
    }

    private UUID entity(Member member, String handle) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO space_entity (id, space_id, kind, handle, name, search_key, version, created_by, "
                + "created_at, updated_at, deleted_at, deleted_by) VALUES (?, ?, 'brand', ?, ?, ?, 1, ?, ?, ?, ?, ?)",
                id, member.space(), handle, handle, handle, member.id(), now, now, now, member.id());
        entities.add(id);
        return id;
    }

    private void part(UUID entity, UUID asset) {
        jdbc.update("INSERT INTO space_entity_part (id, entity_id, asset_id, role, sort, created_at) "
                + "VALUES (?, ?, ?, 'logo', 0, now())", UUID.randomUUID(), entity, asset);
    }

    /** The entry a delete route writes, inserted with its columns spelled out. */
    private void entryRow(Member member, UUID asset, String name) {
        entryRow(member, asset.toString(), name);
    }

    private void entryRow(Member member, String itemId, String name) {
        jdbc.update("INSERT INTO trash_entry (id, item_type, item_id, owner_id, deleted_by, name, name_key, "
                + "location_code, deleted_at) VALUES (?, 'asset', ?, ?, ?, ?, ?, ?, now())", UUID.randomUUID(), itemId,
                member.id(), member.id(), name, name.toLowerCase(), LOCATION);
    }

    private void record(Member member, UUID asset, String name) {
        recordAt(member, asset, name, Instant.now());
    }

    private void recordAt(Member member, UUID asset, String name, Instant deletedAt) {
        Instant now = Instant.now();
        clock.set(deletedAt);
        transaction.executeWithoutResult(status -> bin.record(
                new TrashRecord("asset", asset.toString(), member.id(), member.id(), name, LOCATION)));
        clock.set(now);
    }

    private long entryCount(UUID asset) {
        return jdbc.queryForObject("SELECT count(*) FROM trash_entry WHERE item_type = 'asset' AND item_id = ?",
                Long.class, asset.toString());
    }

    private long incompleteReleases() {
        return jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE event_type LIKE "
                + "'%AssetFileReleaseRequested' AND completion_date IS NULL", Long.class);
    }

    private static Ref ref(UUID asset) {
        return new Ref("asset", asset.toString());
    }

    private void putObject(String key) {
        try (S3Client store = objectStore()) {
            store.putObject(put -> put.bucket(MEDIA_BUCKET).key(key), RequestBody.fromBytes(new byte[] {1, 2, 3}));
        }
    }

    private TrashPageView list(Member member, String language, String url) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(member.token());
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, language);
        return restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), TrashPageView.class).getBody();
    }

    private AssetPageView library(Member member) {
        return get("/api/v1/assets", member.token(), AssetPageView.class).getBody();
    }

    private <T> ResponseEntity<T> post(String url, Member member, List<Ref> items, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(member.token());
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, "en");
        return restTemplate.exchange(url, HttpMethod.POST, new HttpEntity<>(new ItemsRequest(items), headers), type);
    }
}
