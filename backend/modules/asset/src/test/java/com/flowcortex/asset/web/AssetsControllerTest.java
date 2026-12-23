package com.flowcortex.asset.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.api.AssetUser;
import com.flowcortex.asset.application.AssetLinks;
import com.flowcortex.asset.application.AssetMutations;
import com.flowcortex.asset.application.AssetMutations.BulkResult;
import com.flowcortex.asset.application.AssetMutations.SkipReason;
import com.flowcortex.asset.application.AssetMutations.Skipped;
import com.flowcortex.asset.application.AssetViews.Counts;
import com.flowcortex.asset.application.AssetViews.Group;
import com.flowcortex.asset.application.AssetViews.GroupPage;
import com.flowcortex.asset.application.AssetViews.Item;
import com.flowcortex.asset.application.AssetViews.Page;
import com.flowcortex.asset.application.AssetViews.SpaceUsage;
import com.flowcortex.asset.application.AssetViews.Tag;
import com.flowcortex.asset.application.AssetViews.Uploads;
import com.flowcortex.asset.application.AssetViews.Usage;
import com.flowcortex.asset.application.RunResults;
import com.flowcortex.asset.application.RunResults.RunResult;
import com.flowcortex.asset.application.SpaceAssetLibrary;
import com.flowcortex.asset.domain.AssetRequestRejected;
import com.flowcortex.asset.domain.RegistrationView;
import com.flowcortex.asset.web.AssetBodies.AssetBulkBody;
import com.flowcortex.asset.web.AssetBodies.AssetPatchBody;
import com.flowcortex.asset.web.AssetCaller.Caller;
import com.flowcortex.asset.web.AssetResponses.AssetBulkResponse;
import com.flowcortex.asset.web.AssetResponses.AssetGroupPageResponse;
import com.flowcortex.asset.web.AssetResponses.AssetItemResponse;
import com.flowcortex.asset.web.AssetResponses.AssetLinkResponse;
import com.flowcortex.asset.web.AssetResponses.AssetPageResponse;
import com.flowcortex.asset.web.AssetResponses.AssetTagListResponse;
import com.flowcortex.asset.web.AssetResponses.AssetUsageResponse;
import com.flowcortex.asset.web.AssetResponses.RunResultListResponse;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.space.api.SpaceAction;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.ObjectMapper;

class AssetsControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-11T10:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssetCaller caller = mock(AssetCaller.class);
    private final SpaceAssetLibrary library = mock(SpaceAssetLibrary.class);
    private final AssetLinks links = mock(AssetLinks.class);
    private final RunResults runResults = mock(RunResults.class);
    private final AssetMutations mutations = mock(AssetMutations.class);
    private final AssetsController controller = new AssetsController(caller, library, links, runResults, mutations);

    private final UUID userId = UUID.randomUUID();
    private final UUID spaceId = UUID.randomUUID();
    private final Jwt jwt = Jwt.withTokenValue("tok").header("alg", "none").subject(userId.toString()).build();

    @BeforeEach
    void setUp() {
        Caller resolved = new Caller(userId, spaceId);
        when(caller.require(jwt)).thenReturn(resolved);
        when(caller.require(jwt, SpaceAction.ASSET_WRITE)).thenReturn(resolved);
    }

    private static Item sampleItem(UUID id) {
        return new Item(id, "image", "Poster", "run", "image/png", 2048L, NOW, UUID.randomUUID(),
                UUID.randomUUID(), "WF", true, List.of("Hero"), false, "https://cdn.example/thumb");
    }

    @Test
    void listGroupsUsageTagsRunResultsAndGetReturnMappedResponses() {
        UUID assetId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Item item = sampleItem(assetId);
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();

        when(library.list(spaceId, params)).thenReturn(
                new Page(List.of(item), 1, new Counts(1, 0, 1, 0, 0, 1), "next", NOW));
        ResponseEntity<AssetPageResponse> listRes = controller.list(jwt, params);
        assertThat(listRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listRes.getBody().items()).hasSize(1);
        assertThat(listRes.getBody().meta().nextCursor()).isEqualTo("next");
        assertThat(listRes.getBody().meta().counts().image()).isEqualTo(1);

        when(library.groups(spaceId, params)).thenReturn(
                new GroupPage(List.of(new Group("upload", null, 1, 1, NOW, List.of(item))), 1, NOW));
        ResponseEntity<AssetGroupPageResponse> groupRes = controller.groups(jwt, params);
        assertThat(groupRes.getBody().groups()).hasSize(1);
        assertThat(groupRes.getBody().meta().totalGroups()).isEqualTo(1);

        when(library.usage(spaceId)).thenReturn(
                new SpaceUsage(new Usage(4, 940), new Usage(1, 500), new Usage(1, 300), new Usage(1, 100),
                        new Usage(1, 40), new Uploads(15, 1_000)));
        ResponseEntity<AssetUsageResponse> usageRes = controller.usage(jwt);
        assertThat(usageRes.getBody().total().bytes()).isEqualTo(940);
        assertThat(usageRes.getBody().byKind().audio().count()).isEqualTo(1);
        assertThat(usageRes.getBody().byKind().document().bytes()).isEqualTo(40);
        assertThat(usageRes.getBody().uploads().usedBytes()).isEqualTo(15);
        assertThat(usageRes.getBody().uploads().maxBytes()).isEqualTo(1_000);

        when(library.tags(spaceId)).thenReturn(List.of(new Tag("Hero", 4)));
        ResponseEntity<AssetTagListResponse> tagsRes = controller.tags(jwt);
        assertThat(tagsRes.getBody().tags()).hasSize(1);
        assertThat(tagsRes.getBody().tags().get(0).label()).isEqualTo("Hero");

        when(runResults.results(spaceId, userId, List.of(runId.toString()))).thenReturn(
                List.of(new RunResult(runId, 1, List.of("image"), List.of("https://cdn.example/t"),
                        RegistrationView.DONE)));
        ResponseEntity<RunResultListResponse> rrRes = controller.runResults(jwt, List.of(runId.toString()));
        assertThat(rrRes.getBody().results()).hasSize(1);
        assertThat(rrRes.getBody().results().get(0).thumbnails().get(0).url()).isEqualTo("https://cdn.example/t");
        assertThat(rrRes.getBody().results().get(0).registration()).isEqualTo("done");

        when(library.one(spaceId, assetId.toString())).thenReturn(item);
        ResponseEntity<AssetItemResponse> getRes = controller.get(jwt, assetId.toString());
        assertThat(getRes.getBody().id()).isEqualTo(assetId);
    }

    @Test
    void updateTrashBulkAndLinksDelegateAndValidateForceFlag() {
        UUID assetId = UUID.randomUUID();
        UUID skippedMissing = UUID.randomUUID();
        UUID skippedBusy = UUID.randomUUID();
        Item item = sampleItem(assetId);
        when(library.one(spaceId, assetId.toString())).thenReturn(item);

        ResponseEntity<AssetItemResponse> updated = controller.update(jwt, assetId.toString(),
                JSON.readTree("{\"title\":\"Updated\"}"));
        assertThat(updated.getBody().id()).isEqualTo(assetId);
        verify(mutations).update(eq(spaceId), eq(assetId.toString()), any());

        assertThat(controller.trash(jwt, assetId.toString(), null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(controller.trash(jwt, assetId.toString(), "false").getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(controller.trash(jwt, assetId.toString(), "true").getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(mutations).trash(spaceId, userId, assetId.toString(), true);
        assertThatThrownBy(() -> controller.trash(jwt, assetId.toString(), "yes"))
                .isInstanceOf(AssetRequestRejected.class)
                .extracting(e -> ((AssetRequestRejected) e).parameter()).isEqualTo("force");

        AssetUser user = new AssetUser(UUID.randomUUID(), "brand", "Brand");
        when(mutations.bulk(eq(spaceId), eq(userId), any())).thenReturn(new BulkResult(
                List.of(assetId),
                List.of(
                        new Skipped(skippedMissing, SkipReason.NOT_FOUND, null),
                        new Skipped(skippedBusy, SkipReason.IN_USE, List.of(user)))));
        ResponseEntity<AssetBulkResponse> bulkRes = controller.bulk(jwt,
                JSON.readTree("{\"ids\":[\"" + assetId + "\"],\"action\":\"favorite\"}"));
        assertThat(bulkRes.getBody().succeeded()).containsExactly(assetId);
        assertThat(bulkRes.getBody().skipped()).hasSize(2);
        assertThat(bulkRes.getBody().skipped().get(0).usage()).isNull();
        assertThat(bulkRes.getBody().skipped().get(1).usage().entities()).hasSize(1);

        AssetFileLink dl = new AssetFileLink("https://dl.example", NOW.plusSeconds(60));
        AssetFileLink view = new AssetFileLink("https://view.example", NOW.plusSeconds(60));
        when(links.downloadUrl(spaceId, assetId.toString())).thenReturn(dl);
        when(links.viewUrl(spaceId, assetId.toString())).thenReturn(view);
        ResponseEntity<AssetLinkResponse> dlRes = controller.downloadUrl(jwt, assetId.toString());
        ResponseEntity<AssetLinkResponse> viewRes = controller.viewUrl(jwt, assetId.toString());
        assertThat(dlRes.getBody().url()).isEqualTo("https://dl.example");
        assertThat(viewRes.getBody().url()).isEqualTo("https://view.example");

        AssetPatchBody patchBody = new AssetPatchBody("T", true, List.of("a"));
        AssetBulkBody bulkBody = new AssetBulkBody(List.of(assetId), "tag", "a", false);
        assertThat(patchBody.title()).isEqualTo("T");
        assertThat(bulkBody.action()).isEqualTo("tag");
    }
}
