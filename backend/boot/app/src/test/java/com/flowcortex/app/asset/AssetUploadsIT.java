package com.flowcortex.app.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.flowcortex.app.media.ImageFixtures;
import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.asset.application.LibraryFileKept;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.media.api.StoredDriveFile;
import com.flowcortex.space.api.SessionSpaces;
import com.flowcortex.space.api.SpaceAccess;
import com.flowcortex.space.api.SpaceAction;
import com.flowcortex.user.api.UserView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Tag;

/**
 * Uploading straight into the library over HTTP with spaces on and a real login: grant, PUT to the real object
 * store, save, then the asset is listed, found without accents and downloaded under its name; and each refusal.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"flowcortex.spaces.enabled=true", "flowcortex.trash.enabled=true"})
@AutoConfigureTestRestTemplate
class AssetUploadsIT extends AbstractWorkflowHttpIT {

    private static final String ASSETS = "/api/v1/assets";
    private static final String UPLOADS = ASSETS + "/uploads";
    private static final long LIMIT = 5_368_709_120L;

    record GrantView(UUID uploadId, String url, Map<String, String> headers) {
    }

    record ItemView(UUID id, String kind, String title, String source, String mimeType, long bytes, UUID runId) {
    }

    record PageView(List<ItemView> items) {
    }

    record LinkView(String url) {
    }

    record ProblemView(int status, String detail, String code, Map<String, String> errors) {
    }

    private record Member(UUID userId, UUID spaceId, String token) {
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SessionSpaces sessionSpaces;

    @MockitoSpyBean
    private SpaceAccess spaceAccess;

    @MockitoSpyBean
    private MediaJobs mediaJobs;

    @Autowired
    private FailedEventPublications failedPublications;

    private final List<UUID> spaces = new ArrayList<>();

    @AfterEach
    void removeRows() {
        spaces.forEach(space -> jdbc.update("DELETE FROM space_asset WHERE space_id = ?", space));
        jdbc.update("DELETE FROM event_publication WHERE event_type LIKE '%LibraryFileKept'");
    }

    @Test
    void anImageAndEachDocumentTypeIsSavedKeptListedFoundAndDownloadedUnderItsName() throws Exception {
        Member member = member("upload-docs");
        Map<String, byte[]> files = Map.of(
                "Ảnh bìa.png", ImageFixtures.png(),
                "Báo giá Tết.pdf", "%PDF-1.7\n%%EOF".getBytes(StandardCharsets.US_ASCII),
                "Hợp đồng.docx", zip("[Content_Types].xml", "word/document.xml"),
                "Giới thiệu.pptx", zip("[Content_Types].xml", "ppt/presentation.xml"));

        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            GrantView grant = upload(member, file.getKey(), file.getValue());

            ResponseEntity<ItemView> saved = save(member, grant.uploadId(), file.getKey(), ItemView.class);

            assertThat(saved.getStatusCode()).as(file.getKey()).isEqualTo(HttpStatus.CREATED);
            ItemView item = saved.getBody();
            assertThat(item.source()).isEqualTo("library");
            assertThat(item.kind()).isEqualTo(file.getKey().endsWith(".png") ? "image" : "document");
            assertThat(item.title()).isEqualTo(file.getKey().substring(0, file.getKey().lastIndexOf('.')));
            assertThat(item.bytes()).isPositive();
            assertThat(item.runId()).isNull();
            String key = objectKeyOf(item.id());
            assertThat(key).isEqualTo("drive/" + member.spaceId() + "/" + item.id());
            awaitRetention(key, "drive-file");
        }

        assertThat(page(member, "?kind=document").items()).hasSize(3);
        assertThat(page(member, "?source=library").items()).hasSize(4);
        ItemView found = page(member, "?q=bao gia tet").items().getFirst();
        assertThat(found.title()).isEqualTo("Báo giá Tết");
        LinkView link = send(HttpMethod.GET, ASSETS + "/" + found.id() + "/download-url", member, null,
                LinkView.class).getBody();
        String disposition;
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<byte[]> download = client.send(HttpRequest.newBuilder(URI.create(link.url())).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertThat(download.statusCode()).isEqualTo(200);
            assertThat(download.body()).isEqualTo(files.get("Báo giá Tết.pdf"));
            disposition = download.headers().firstValue("content-disposition").orElseThrow();
        }
        assertThat(URLDecoder.decode(disposition.replace("+", "%2B"), StandardCharsets.UTF_8))
                .contains("Báo giá Tết.pdf");
    }

    @Test
    void savingTheSameUploadAgainAnswers200WithTheSameAsset() {
        Member member = member("upload-twice");
        GrantView grant = upload(member, "logo.png", ImageFixtures.png());
        ItemView first = save(member, grant.uploadId(), "logo.png", ItemView.class).getBody();

        ResponseEntity<ItemView> again = save(member, grant.uploadId(), "logo.png", ItemView.class);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(again.getBody().id()).isEqualTo(first.id());
        assertThat(rows(member)).isOne();
    }

    @Test
    void twoSavesOfOneUploadAtOnceAnswerWithOneAsset() {
        Member member = member("upload-parallel");
        GrantView grant = upload(member, "logo.png", ImageFixtures.png());

        CompletableFuture<ResponseEntity<ItemView>> first = CompletableFuture
                .supplyAsync(() -> save(member, grant.uploadId(), "logo.png", ItemView.class));
        CompletableFuture<ResponseEntity<ItemView>> second = CompletableFuture
                .supplyAsync(() -> save(member, grant.uploadId(), "logo.png", ItemView.class));

        assertThat(first.join().getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(second.join().getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(second.join().getBody().id()).isEqualTo(first.join().getBody().id());
        assertThat(rows(member)).isOne();
        awaitRetention(objectKeyOf(first.join().getBody().id()), "drive-file");
    }

    @Test
    void aPurgedUploadsFileGoesBackToExpiry() {
        Member member = member("upload-purge");
        GrantView grant = upload(member, "logo.png", ImageFixtures.png());
        UUID asset = save(member, grant.uploadId(), "logo.png", ItemView.class).getBody().id();
        String key = objectKeyOf(asset);
        awaitRetention(key, "drive-file");

        send(HttpMethod.DELETE, ASSETS + "/" + asset, member, null, Void.class);
        send(HttpMethod.POST, "/api/v1/trash/purge", member,
                Map.of("items", List.of(Map.of("type", "asset", "id", asset.toString()))), String.class);

        assertThat(rows(member)).isZero();
        awaitRetention(key, "drive-pending");
    }

    @Test
    void aStoreFailureKeepsThePublicationAndTheRetryConfirmsTheFileEvenFromTheTrash() {
        Member member = member("upload-retry");
        doThrow(new MediaStoreUnavailableException("down", new RuntimeException("boom")))
                .doCallRealMethod().when(mediaJobs).confirmDriveFile(argThat((StoredDriveFile file) -> file != null
                        && file.objectKey().startsWith("drive/" + member.spaceId() + "/")));
        GrantView grant = upload(member, "logo.png", ImageFixtures.png());

        ResponseEntity<ItemView> saved = save(member, grant.uploadId(), "logo.png", ItemView.class);

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID asset = saved.getBody().id();
        String key = objectKeyOf(asset);
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(confirmations(" AND status = 'FAILED'")).isOne());
        assertThat(retention(key)).isEqualTo("drive-pending");
        send(HttpMethod.DELETE, ASSETS + "/" + asset, member, null, Void.class);

        failedPublications.resubmit(ResubmissionOptions.defaults()
                .withFilter(publication -> publication.getEvent() instanceof LibraryFileKept));

        awaitRetention(key, "drive-file");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(confirmations("")).isZero());
        assertThat(rows(member)).isOne();
    }

    @Test
    void aTypeOrSizeTheLibraryDoesNotTakeIsRefusedOnItsField() {
        Member member = member("upload-type");

        ResponseEntity<ProblemView> type = grantFor(member, "page.html", 10, ProblemView.class);
        ResponseEntity<ProblemView> size = grantFor(member, "a.pdf", 1_000_000_000L, ProblemView.class);

        assertThat(type.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(type.getBody().errors()).containsOnlyKeys("fileName");
        assertThat(type.getBody().errors().get("fileName")).contains("pptx");
        assertThat(size.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(size.getBody().errors()).containsOnlyKeys("size");
    }

    @Test
    void contentThatIsNotWhatTheNameClaimsIsRefusedAndNoAssetExists() {
        Member member = member("upload-content");
        GrantView grant = upload(member, "offer.pdf", ImageFixtures.png());

        ResponseEntity<ProblemView> refused = save(member, grant.uploadId(), "offer.pdf", ProblemView.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(refused.getBody().errors()).containsOnlyKeys("uploadId");
        assertThat(rows(member)).isZero();
    }

    @Test
    void anotherMembersUploadIsRefused() {
        Member owner = member("upload-owner");
        Member other = member("upload-other");
        GrantView grant = upload(owner, "logo.png", ImageFixtures.png());

        ResponseEntity<ProblemView> refused = save(other, grant.uploadId(), "logo.png", ProblemView.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(refused.getBody().errors()).containsOnlyKeys("uploadId");
        assertThat(rows(other)).isZero();
    }

    @Test
    void aFullLibraryRefusesTheGrantWith409() {
        Member member = member("upload-full");
        jdbc.update("INSERT INTO space_asset (id, space_id, owner_id, media_asset_id, source, kind, title, "
                + "title_base, title_version, bucket, object_key, mime_type, bytes, created_at) "
                + "VALUES (?, ?, ?, ?, 'library', 'video', 'Big', 'Big', 1, ?, ?, 'video/mp4', ?, ?)",
                UUID.randomUUID(), member.spaceId(), member.userId(), UUID.randomUUID(), MEDIA_BUCKET,
                "drive/" + member.spaceId() + "/" + UUID.randomUUID(), LIMIT - 10, Timestamp.from(Instant.now()));

        ResponseEntity<ProblemView> refused = grantFor(member, "a.pdf", 11, ProblemView.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(refused.getBody().code()).isEqualTo("asset.uploadQuotaExceeded");
        assertThat(grantFor(member, "a.pdf", 10, GrantView.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void aMemberWithoutAssetWriteCanNeitherAskForAnUrlNorSave() {
        Member member = member("upload-readonly");
        doAnswer(call -> {
            Supplier<? extends RuntimeException> notFound = call.getArgument(3);
            throw notFound.get();
        }).when(spaceAccess).assertCan(eq(member.userId()), eq(SpaceAction.ASSET_WRITE), any(), any());

        assertThat(grantFor(member, "a.pdf", 10, ProblemView.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(save(member, UUID.randomUUID(), "a.pdf", ProblemView.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void noTokenIs401() {
        for (String path : List.of(UPLOADS, ASSETS)) {
            ResponseEntity<String> response = restTemplate.exchange(path, HttpMethod.POST,
                    new HttpEntity<>(Map.of("fileName", "a.pdf", "size", 1)), String.class);
            assertThat(response.getStatusCode()).as(path).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    private Member member(String prefix) {
        UserView user = newUser(prefix);
        UUID space = sessionSpaces.sessionSpace(user.id()).spaceId();
        spaces.add(space);
        return new Member(user.id(), space, loginAs(user));
    }

    private <T> ResponseEntity<T> grantFor(Member member, String fileName, long size, Class<T> type) {
        return send(HttpMethod.POST, UPLOADS, member, Map.of("fileName", fileName, "size", size), type);
    }

    /** Takes a grant and PUTs {@code body} to the object it names, as the member's browser would. */
    private GrantView upload(Member member, String fileName, byte[] body) {
        ResponseEntity<GrantView> granted = grantFor(member, fileName, body.length, GrantView.class);
        assertThat(granted.getStatusCode()).as(fileName).isEqualTo(HttpStatus.CREATED);
        GrantView grant = granted.getBody();
        String path = URI.create(grant.url()).getPath().substring(1);
        int slash = path.indexOf('/');
        try (S3Client store = objectStore()) {
            store.putObject(o -> o.bucket(path.substring(0, slash)).key(path.substring(slash + 1))
                    .contentType(grant.headers().get("Content-Type")), RequestBody.fromBytes(body));
        }
        return grant;
    }

    private <T> ResponseEntity<T> save(Member member, UUID uploadId, String fileName, Class<T> type) {
        return send(HttpMethod.POST, ASSETS, member, Map.of("uploadId", uploadId, "fileName", fileName), type);
    }

    private PageView page(Member member, String query) {
        return send(HttpMethod.GET, ASSETS + query, member, null, PageView.class).getBody();
    }

    private <T> ResponseEntity<T> send(HttpMethod method, String path, Member member, Object body, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(member.token());
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), type);
    }

    private long rows(Member member) {
        return jdbc.queryForObject("SELECT count(*) FROM space_asset WHERE space_id = ?", Long.class,
                member.spaceId());
    }

    private String objectKeyOf(UUID assetId) {
        return jdbc.queryForObject("SELECT object_key FROM space_asset WHERE id = ?", String.class, assetId);
    }

    /** The stored publications owing a confirmation; {@code condition} narrows them. */
    private long confirmations(String condition) {
        return jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE event_type LIKE '%LibraryFileKept'"
                + condition, Long.class);
    }

    private void awaitRetention(String key, String expected) {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(retention(key)).isEqualTo(expected));
    }

    private String retention(String key) {
        try (S3Client store = objectStore()) {
            return store.getObjectTagging(o -> o.bucket(MEDIA_BUCKET).key(key)).tagSet().stream()
                    .filter(tag -> "flowcortex-retention".equals(tag.key())).map(Tag::value).findFirst().orElse(null);
        }
    }

    private static byte[] zip(String... entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (String entry : entries) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.write('<');
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
