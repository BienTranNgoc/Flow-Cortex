package com.flowcortex.drive.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.item.DriveUploadsController.DriveUploadRequest;
import com.flowcortex.drive.item.DriveUploadsController.DriveUploadResponse;
import com.flowcortex.drive.web.DriveCaller;
import com.flowcortex.drive.web.DriveCaller.Caller;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.shared.web.LocalizedStatusException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class DriveUploadsControllerTest {

    private static final Instant EXPIRES = Instant.parse("2026-11-10T09:00:00Z");

    private final DriveCaller driveCaller = mock(DriveCaller.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final DriveUploadsController controller = new DriveUploadsController(driveCaller, mediaJobs);

    private final Jwt jwt = mock(Jwt.class);
    private final Caller caller = new Caller(UUID.randomUUID(), UUID.randomUUID());

    @BeforeEach
    void setUp() {
        when(driveCaller.require(jwt)).thenReturn(caller);
    }

    @Test
    void requestUploadReturnsCreatedGrantWhenMediaEnabled() {
        UUID uploadId = UUID.randomUUID();
        UploadGrant grant = new UploadGrant(uploadId, "https://put.example/upload", "PUT",
                Map.of("Content-Type", "image/png"), EXPIRES, 10_000L);
        when(mediaJobs.isEnabled()).thenReturn(true);
        when(mediaJobs.prepareUpload(UploadPurpose.DRIVE_ITEM, caller.userId(), "logo.png", 1024L)).thenReturn(grant);

        ResponseEntity<DriveUploadResponse> response = controller.requestUpload(jwt,
                new DriveUploadRequest("logo.png", 1024L));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isEqualTo(new DriveUploadResponse(uploadId, "https://put.example/upload",
                "PUT", Map.of("Content-Type", "image/png"), EXPIRES, 10_000L));
    }

    @Test
    void requestUploadThrows503WhenMediaDisabled() {
        when(mediaJobs.isEnabled()).thenReturn(false);

        assertThatThrownBy(() -> controller.requestUpload(jwt, new DriveUploadRequest("logo.png", 1024L)))
                .isInstanceOfSatisfying(LocalizedStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getDetailMessageCode()).isEqualTo("media.disabled");
                });

        verify(mediaJobs, never()).prepareUpload(UploadPurpose.DRIVE_ITEM, caller.userId(), "logo.png", 1024L);
    }
}
