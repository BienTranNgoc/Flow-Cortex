package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.domain.NewSpaceAsset;
import com.flowcortex.asset.infrastructure.SpaceAssetStore;
import com.flowcortex.asset.infrastructure.SpaceAssetStore.InsertOutcome;
import com.flowcortex.asset.infrastructure.SpaceAssetStore.LibraryUpload;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.media.api.StoredDriveFile;
import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;

class AssetUploadsTest {

    private static final long MAX = 100L * 1024 * 1024;

    private final MediaJobs media = mock(MediaJobs.class);
    private final SpaceAssetStore store = mock(SpaceAssetStore.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final AssetUploads uploads = new AssetUploads(media, store, new AssetLibraryProperties(MAX), events,
            transactions);

    private final UUID user = UUID.randomUUID();
    private final UUID space = UUID.randomUUID();
    private final UUID upload = UUID.randomUUID();
    private final StoredDriveFile file = new StoredDriveFile("media", "drive/s/a", "a.pdf", "application/pdf", 40L,
            "document");

    @BeforeEach
    void setUp() {
        when(media.isEnabled()).thenReturn(true);
        when(store.findLibraryUpload(space, user, upload)).thenReturn(Optional.empty());
        when(media.keepLibraryFile(any(), any(), any(), any())).thenReturn(file);
        when(store.insertUploadWithinQuota(any(), anyLong())).thenReturn(InsertOutcome.INSERTED);
    }

    private UUID create() {
        return uploads.create(user, space, upload, "Báo giá Tết.pdf").assetId();
    }

    private void assertUnavailable(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(LocalizedStatusException.class, e -> {
            assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(e.getDetailMessageCode()).isEqualTo(code);
        });
    }

    @Test
    void aSavedUploadIsInsertedWithTheConfirmationItOwesInOneTransaction() {
        AssetUploads.Created created = uploads.create(user, space, upload, "Báo giá Tết.pdf");

        ArgumentCaptor<NewSpaceAsset> row = ArgumentCaptor.forClass(NewSpaceAsset.class);
        InOrder order = inOrder(media, transactions, store, events);
        order.verify(media).keepLibraryFile(user, upload, space, created.assetId());
        order.verify(transactions).getTransaction(any());
        order.verify(store).insertUploadWithinQuota(row.capture(), org.mockito.ArgumentMatchers.eq(MAX));
        order.verify(events).publishEvent(new LibraryFileKept(created.assetId()));
        order.verify(transactions).commit(any());
        verify(media, never()).confirmDriveFile(any());
        assertThat(created.existed()).isFalse();
        assertThat(row.getValue()).isEqualTo(new NewSpaceAsset(created.assetId(), space, user, upload, "library",
                "document", "Báo giá Tết", "Báo giá Tết", 1, "media", "drive/s/a", "application/pdf", 40L, null, null,
                null, null));
    }

    @Test
    void mediaOffIsRefusedBeforeAnything() {
        when(media.isEnabled()).thenReturn(false);

        assertUnavailable(this::create, "media.disabled");
        assertUnavailable(() -> uploads.requestUpload(user, space, "a.pdf", 1L), "media.disabled");
        verify(media, never()).keepLibraryFile(any(), any(), any(), any());
    }

    @Test
    void refusedContentInsertsNothing() {
        when(media.keepLibraryFile(any(), any(), any(), any())).thenThrow(
                new UploadRejectedException("uploadId", new LocalizedMessage("upload.documentMismatch", "PDF")));

        assertThatThrownBy(this::create).isInstanceOf(UploadRejectedException.class);
        verify(store, never()).insertUploadWithinQuota(any(), anyLong());
    }

    @Test
    void anUnreachableStoreIsAskedToTryAgainAndInsertsNothing() {
        when(media.keepLibraryFile(any(), any(), any(), any()))
                .thenThrow(new MediaStoreUnavailableException("down", null));

        assertUnavailable(this::create, "asset.storeUnavailable");
        verify(store, never()).insertUploadWithinQuota(any(), anyLong());
    }

    @Test
    void aLibraryFullAfterTheCopyReleasesIt() {
        when(store.insertUploadWithinQuota(any(), anyLong())).thenReturn(InsertOutcome.FULL);

        assertThatThrownBy(this::create).isInstanceOfSatisfying(ConflictException.class,
                e -> assertThat(e.getCode()).isEqualTo("asset.uploadQuotaExceeded"));
        verify(media).releaseDriveFile(file);
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void aFailedInsertReleasesTheCopyAndKeepsTheFailure() {
        RuntimeException failure = new IllegalStateException("database down");
        when(store.insertUploadWithinQuota(any(), anyLong())).thenThrow(failure);

        assertThatThrownBy(this::create).isSameAs(failure);
        verify(media).releaseDriveFile(file);
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void aRepeatedSaveAnswersWithTheAssetAndTouchesNoFile() {
        UUID existing = UUID.randomUUID();
        when(store.findLibraryUpload(space, user, upload))
                .thenReturn(Optional.of(new LibraryUpload(existing, false)));

        AssetUploads.Created created = uploads.create(user, space, upload, "a.pdf");

        assertThat(created).isEqualTo(new AssetUploads.Created(existing, true));
        verify(media, never()).keepLibraryFile(any(), any(), any(), any());
    }

    @Test
    void theLoserOfASimultaneousSaveReleasesItsCopyAndAnswersWithTheWinner() {
        UUID winner = UUID.randomUUID();
        when(store.findLibraryUpload(space, user, upload)).thenReturn(Optional.empty())
                .thenReturn(Optional.of(new LibraryUpload(winner, false)));
        when(store.insertUploadWithinQuota(any(), anyLong())).thenReturn(InsertOutcome.EXISTS);

        assertThat(uploads.create(user, space, upload, "a.pdf")).isEqualTo(new AssetUploads.Created(winner, true));
        verify(media).releaseDriveFile(file);
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void anAssetAlreadyInTheTrashIsNotFound() {
        when(store.findLibraryUpload(space, user, upload))
                .thenReturn(Optional.of(new LibraryUpload(UUID.randomUUID(), true)));

        assertThatThrownBy(this::create).isInstanceOf(NotFoundException.class);
        verify(media, never()).keepLibraryFile(any(), any(), any(), any());
    }

    @Test
    void aGrantThatFitsExactlyIsIssuedAndOneByteMoreIsRefusedSayingWhatIsLeft() {
        UploadGrant grant = new UploadGrant(upload, "http://put", "PUT", Map.of(), Instant.EPOCH, MAX);
        when(media.prepareUpload(org.mockito.ArgumentMatchers.eq(UploadPurpose.LIBRARY_ASSET),
                org.mockito.ArgumentMatchers.eq(user), any(), anyLong())).thenReturn(grant);
        when(store.uploadedBytes(space)).thenReturn(MAX - 10L * 1024 * 1024);

        assertThat(uploads.requestUpload(user, space, "a.mp4", 10L * 1024 * 1024)).isSameAs(grant);
        assertThatThrownBy(() -> uploads.requestUpload(user, space, "a.mp4", 10L * 1024 * 1024 + 1))
                .isInstanceOfSatisfying(ConflictException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("asset.uploadQuotaExceeded");
                    assertThat(e.getDetail().args()).containsExactly(10L, 100L);
                });
    }
}
