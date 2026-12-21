package com.flowcortex.content.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.content.media.ContentMediaService.MediaItem;
import com.flowcortex.content.web.ContentProblemException;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.StoredContentMedia;
import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.user.api.UserDirectory;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

class ContentMediaServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-11T08:00:00Z");

    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final ContentMediaRepository repository = mock(ContentMediaRepository.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final ContentMediaService service = new ContentMediaService(mediaJobs, repository, users,
            Clock.fixed(NOW, ZoneOffset.UTC), txManager);
    private final UUID caller = UUID.randomUUID();
    private final UUID upload = UUID.randomUUID();
    private final StoredContentMedia stored = new StoredContentMedia("flowcortex-media", "content/abc", "image/png",
            "image", 40);

    @BeforeEach
    void mediaOn() {
        when(mediaJobs.isEnabled()).thenReturn(true);
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    }

    @ParameterizedTest
    @CsvSource({
            "upload.typeOne,content.media.rejected.type",
            "upload.typeMany,content.media.rejected.type",
            "upload.sizeMegabytes,content.media.rejected.size",
            "upload.sizeBytes,content.media.rejected.size",
            "upload.invalidImage,content.media.rejected.content",
            "upload.invalidVideo,content.media.rejected.content",
            "upload.imageTooLarge,content.media.rejected.pixels",
            "upload.again,content.media.rejected.uploadAgain",
            "upload.somethingNew,content.media.rejected.uploadAgain"})
    void aRefusedGrantOrRegistrationNamesTheLibraryReason(String engineCode, String expectedCode) {
        UploadRejectedException refusal = new UploadRejectedException("uploadId", new LocalizedMessage(engineCode));
        when(mediaJobs.prepareUpload(any(), any(), anyString(), anyLong())).thenThrow(refusal);
        when(mediaJobs.keepContentMedia(any(), any(), any())).thenThrow(refusal);

        for (Runnable call : List.<Runnable>of(() -> service.grant(caller, "a.png", 10),
                () -> service.register(caller, upload, "a.png"))) {
            assertThatThrownBy(call::run).isInstanceOfSatisfying(ContentProblemException.class, e -> {
                assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(e.code()).isEqualTo("content-media-rejected");
                assertThat(e.detail().code()).isEqualTo(expectedCode);
            });
        }
        verify(repository, never()).save(any());
    }

    @Test
    void aFailedInsertHandsTheKeptCopyBackAndRethrowsTheFailure() {
        when(mediaJobs.keepContentMedia(any(), any(), any())).thenReturn(stored);
        IllegalStateException failure = new IllegalStateException("insert failed");
        when(repository.save(any())).thenThrow(failure);

        assertThatThrownBy(() -> service.register(caller, upload, "a.png")).isSameAs(failure);

        verify(mediaJobs).releaseContentMedia(stored);
    }

    @Test
    void aFailedReleaseDoesNotHideTheInsertFailure() {
        when(mediaJobs.keepContentMedia(any(), any(), any())).thenReturn(stored);
        IllegalStateException failure = new IllegalStateException("insert failed");
        when(repository.save(any())).thenThrow(failure);
        doThrow(new IllegalStateException("store down")).when(mediaJobs).releaseContentMedia(stored);

        assertThatThrownBy(() -> service.register(caller, upload, "a.png")).isSameAs(failure);
    }

    @Test
    void grantAndRegisterRefuseWhenMediaIsDisabled() {
        when(mediaJobs.isEnabled()).thenReturn(false);

        assertThatThrownBy(() -> service.grant(caller, "a.png", 10))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.code()).isEqualTo("content-media-unavailable");
                });
        assertThatThrownBy(() -> service.register(caller, upload, "a.png"))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.code()).isEqualTo("content-media-unavailable");
                });
    }

    @Test
    void grantDelegatesToMediaJobs() {
        UploadGrant grant = new UploadGrant(upload, "https://put.example", "PUT", Map.of(), NOW.plusSeconds(60), 1024);
        when(mediaJobs.prepareUpload(UploadPurpose.CONTENT_MEDIA, caller, "hero.png", 500)).thenReturn(grant);

        assertThat(service.grant(caller, "hero.png", 500)).isSameAs(grant);
    }

    @Test
    void registerKeepsSavesStripsNameAndResolvesUploaderEmail() {
        when(mediaJobs.keepContentMedia(any(), any(), any())).thenReturn(stored);
        when(users.findEmailsByIds(List.of(caller))).thenReturn(Map.of(caller, "admin@nodi.dev"));

        MediaItem item = service.register(caller, upload, "  hero.png  ");

        assertThat(item.id()).isNotNull();
        assertThat(item.kind()).isEqualTo("image");
        assertThat(item.contentType()).isEqualTo("image/png");
        assertThat(item.sizeBytes()).isEqualTo(40);
        assertThat(item.fileName()).isEqualTo("hero.png");
        assertThat(item.uploaderEmail()).isEqualTo("admin@nodi.dev");
        assertThat(item.createdAt()).isEqualTo(NOW);
        verify(repository).save(any(ContentMedia.class));
    }

    @Test
    void pageListsAllOrFiltersByKind() {
        UUID id = UUID.randomUUID();
        ContentMedia row = new ContentMedia(id, stored, "hero.png", caller, NOW);
        when(users.findEmailsByIds(List.of(caller))).thenReturn(Map.of(caller, "admin@nodi.dev"));
        when(repository.findAllByOrderByCreatedAtDescIdDesc(PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 20), 1));
        when(repository.findByKindOrderByCreatedAtDescIdDesc("image", PageRequest.of(1, 10)))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(1, 10), 1));

        PageView<MediaItem> all = service.page(null, 0, 20);
        PageView<MediaItem> images = service.page("image", 1, 10);

        assertThat(all.total()).isEqualTo(1);
        assertThat(all.items().getFirst().id()).isEqualTo(id);
        assertThat(images.items().getFirst().kind()).isEqualTo("image");
    }

    @Test
    void downloadSignsKnownAndUnknownContentTypesAndRejectsMissing() {
        UUID id = UUID.randomUUID();
        ContentMedia png = new ContentMedia(id, stored, "hero.png", caller, NOW);
        MediaDownload dlPng = new MediaDownload("https://get.example/png", NOW.plusSeconds(300));
        when(repository.findById(id)).thenReturn(Optional.of(png));
        when(mediaJobs.presignedGet("flowcortex-media", "content/abc", "nodi-media-" + id + ".png")).thenReturn(dlPng);

        assertThat(service.download(id)).isSameAs(dlPng);

        UUID binId = UUID.randomUUID();
        StoredContentMedia unknown = new StoredContentMedia("flowcortex-media", "content/bin",
                "application/octet-stream", "image", 12);
        ContentMedia bin = new ContentMedia(binId, unknown, "raw", caller, NOW);
        MediaDownload dlBin = new MediaDownload("https://get.example/bin", NOW.plusSeconds(300));
        when(repository.findById(binId)).thenReturn(Optional.of(bin));
        when(mediaJobs.presignedGet("flowcortex-media", "content/bin", "nodi-media-" + binId + ".bin"))
                .thenReturn(dlBin);

        assertThat(service.download(binId)).isSameAs(dlBin);

        UUID missing = UUID.randomUUID();
        when(repository.findById(missing)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.download(missing))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.code()).isEqualTo("media-not-found");
                });
    }

    @Test
    void contentMediaEntityLifecycleAndAccessors() {
        ContentMedia blank = new ContentMedia();
        assertThat(blank.getId()).isNull();
        assertThat(blank.isNew()).isTrue();

        UUID id = UUID.randomUUID();
        ContentMedia entity = new ContentMedia(id, stored, "hero.png", caller, NOW);
        assertThat(entity.getId()).isEqualTo(id);
        assertThat(entity.id()).isEqualTo(id);
        assertThat(entity.isNew()).isTrue();
        entity.markStored();
        assertThat(entity.isNew()).isFalse();
        assertThat(entity.bucket()).isEqualTo("flowcortex-media");
        assertThat(entity.objectKey()).isEqualTo("content/abc");
    }
}
