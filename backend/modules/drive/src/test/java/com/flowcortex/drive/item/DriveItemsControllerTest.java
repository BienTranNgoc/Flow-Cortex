package com.flowcortex.drive.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.item.DriveItemService.ItemPatch;
import com.flowcortex.drive.item.DriveItemService.ItemView;
import com.flowcortex.drive.item.DriveItemService.NewItem;
import com.flowcortex.drive.item.DriveItemService.RunOutput;
import com.flowcortex.drive.web.DriveCaller;
import com.flowcortex.drive.web.DriveCaller.Caller;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.shared.web.PageView;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class DriveItemsControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-10T08:00:00Z");
    private static final Instant EXPIRES = NOW.plusSeconds(300);

    private final DriveCaller driveCaller = mock(DriveCaller.class);
    private final DriveItemService service = mock(DriveItemService.class);
    private final DriveItemsController controller = new DriveItemsController(driveCaller, service);

    private final Jwt jwt = mock(Jwt.class);
    private final Caller caller = new Caller(UUID.randomUUID(), UUID.randomUUID());

    @BeforeEach
    void setUp() {
        when(driveCaller.require(jwt)).thenReturn(caller);
    }

    private DriveItemRow textRow(UUID id) {
        return new DriveItemRow(id, caller.spaceId(), caller.userId(), "Voice", "text", "brand_voice_text",
                "Warm", DriveItemRow.SOURCE_TEXT, null, null, null, null, null, null, null, NOW, NOW);
    }

    private DriveItemRow mediaRow(UUID id, UUID runId) {
        return new DriveItemRow(id, caller.spaceId(), caller.userId(), "Clip", "video", "driver_video", null,
                DriveItemRow.SOURCE_RUN_OUTPUT, "flowcortex-media", "runs/r/final.mp4", "final.mp4", "video/mp4",
                99L, runId, 2, NOW, NOW);
    }

    @Test
    void listMapsTextAndMediaItemViewsToResponses() {
        DriveItemRow text = textRow(UUID.randomUUID());
        DriveItemRow media = mediaRow(UUID.randomUUID(), UUID.randomUUID());
        when(service.list(caller.spaceId(), null, null, 0, 20))
                .thenReturn(new PageView<>(List.of(text, media), 0, 20, 2));
        when(service.view(text)).thenReturn(new ItemView(text, null));
        when(service.view(media))
                .thenReturn(new ItemView(media, new MediaDownload("https://signed.example/final.mp4", EXPIRES)));

        ResponseEntity<PageView<DriveItemResponse>> response = controller.list(jwt, 0, 20, null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().items()).hasSize(2);
        DriveItemResponse textResp = response.getBody().items().get(0);
        assertThat(textResp.url()).isNull();
        assertThat(textResp.urlExpiresAt()).isNull();
        assertThat(textResp.textValue()).isEqualTo("Warm");
        DriveItemResponse mediaResp = response.getBody().items().get(1);
        assertThat(mediaResp.url()).isEqualTo("https://signed.example/final.mp4");
        assertThat(mediaResp.urlExpiresAt()).isEqualTo(EXPIRES);
    }

    @Test
    void createHandlesTextAndRunOutputRequests() {
        UUID textId = UUID.randomUUID();
        DriveItemRow text = textRow(textId);
        CreateDriveItemRequest textReq = new CreateDriveItemRequest("Voice", "text", "brand_voice_text", "Warm",
                null, null);
        when(service.create(caller, new NewItem("Voice", "text", "brand_voice_text", "Warm", null, null)))
                .thenReturn(text);
        when(service.view(text)).thenReturn(new ItemView(text, null));

        ResponseEntity<DriveItemResponse> createdText = controller.create(jwt, textReq);

        assertThat(createdText.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(createdText.getHeaders().getLocation()).isEqualTo(URI.create("/api/v1/drive/items/" + textId));
        assertThat(createdText.getBody().id()).isEqualTo(textId);

        UUID runId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        DriveItemRow media = mediaRow(mediaId, runId);
        CreateDriveItemRequest mediaReq = new CreateDriveItemRequest("Clip", "video", "driver_video", null, null,
                new RunOutputRef(runId, 2, "final.mp4"));
        when(service.create(caller, new NewItem("Clip", "video", "driver_video", null, null,
                new RunOutput(runId, 2, "final.mp4")))).thenReturn(media);
        when(service.view(media))
                .thenReturn(new ItemView(media, new MediaDownload("https://signed.example/final.mp4", EXPIRES)));

        ResponseEntity<DriveItemResponse> createdMedia = controller.create(jwt, mediaReq);

        assertThat(createdMedia.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(createdMedia.getBody().runId()).isEqualTo(runId);
        assertThat(createdMedia.getBody().stepOrder()).isEqualTo(2);
    }

    @Test
    void getUpdateAndDeleteDelegateToService() {
        UUID id = UUID.randomUUID();
        DriveItemRow row = textRow(id);
        when(service.get(caller, id)).thenReturn(row);
        when(service.update(caller, id, new ItemPatch("Updated", null, null))).thenReturn(row);
        when(service.view(row)).thenReturn(new ItemView(row, null));

        ResponseEntity<DriveItemResponse> got = controller.get(jwt, id);
        assertThat(got.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(got.getBody().id()).isEqualTo(id);

        ResponseEntity<DriveItemResponse> updated = controller.update(jwt, id,
                new UpdateDriveItemRequest("Updated", null, null));
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Void> deleted = controller.delete(jwt, id);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(service).delete(caller, id);
    }
}
