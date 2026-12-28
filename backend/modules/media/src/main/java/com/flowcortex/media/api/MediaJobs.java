package com.flowcortex.media.api;

import com.flowcortex.media.api.provider.ProviderJob;
import java.io.InputStream;
import java.util.Optional;
import java.util.UUID;
import java.util.List;

/** Port of the media engine for the modules that dispatch remote work. */
public interface MediaJobs {

    /**
     * Validates {@code job} and records it for publication in the caller's transaction, so the job
     * reaches the broker only if that transaction commits.
     * @throws jakarta.validation.ConstraintViolationException if {@code job} breaks the contract; nothing is recorded
     * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction is active
     */
    void enqueue(MediaJob job);

    /** Validates and records a provider job in the caller's transaction. */
    void enqueueProvider(ProviderJob job);

    /** {@code flowcortex.media.enabled}: whether remote steps and uploads are accepted. */
    boolean isEnabled();

    /** @throws IllegalArgumentException if {@code capability} is not a known capability */
    MediaLimits limitsFor(String capability);

    /**
     * The same two bounds for a provider-runtime {@code capability}, which is not a media
     * capability and so has no entry in {@link #limitsFor(String)}: {@code generate_video} runs on
     * its own queue with its own bounds, every other provider capability shares one pair.
     */
    MediaLimits providerLimits(String capability);

    /**
     * Signs an upload of {@code size} bytes to a key derived from {@code purpose}, {@code ownerId} and a new
     * upload id. The type comes from the extension of {@code fileName}, which is not stored anywhere, and must
     * be one the purpose accepts.
     * @throws UploadRejectedException on field {@code fileName} outside the purpose's allowlist, on field
     *         {@code size} out of range
     */
    UploadGrant prepareUpload(UploadPurpose purpose, UUID ownerId, String fileName, long size);

    /**
     * The stored object of {@code ownerId}'s upload {@code uploadId}, re-checked and registered as an asset.
     * The key is derived from both ids, so another owner's upload id finds nothing. The input still points
     * at the upload, which its presigned URL can overwrite: copy it with {@link #copyRunInputs}, bind the
     * copy with {@link #bindRunInputs} and hand the worker only the copy.
     * @throws UploadRejectedException on field {@code uploadId} if the object is missing, too large or not one of
     *         the audio/video types
     */
    MediaAssetInput resolveUpload(UUID ownerId, UUID uploadId);

    /**
     * {@link #resolveUpload} for a run that starts with a document: the upload must be a PDF, DOCX or XLSX file.
     * @throws UploadRejectedException on field {@code uploadId} if the object is missing, too large or another type
     */
    default MediaAssetInput resolveDocumentUpload(UUID ownerId, UUID uploadId) {
        throw new UnsupportedOperationException("resolveDocumentUpload is not implemented");
    }

    /** Whether an output stored in {@code bucket} can be signed for download: only the media bucket's can. */
    boolean isDownloadable(String bucket);

    /**
     * Resolves and registers 1-10 uploads granted for {@code purpose}, preserving their order as
     * {@code image_1..image_N}. An upload granted for another purpose is not found.
     */
    List<MediaAssetInput> resolveImageUploads(UploadPurpose purpose, UUID ownerId, List<UUID> uploadIds);

    /** Validates an owner-scoped run image without registering or copying it. */
    CheckedUploadImage inspectRunImage(UUID ownerId, UUID uploadId);

    /**
     * {@link #inspectRunImage} for an image kept in the media bucket. The caller must have found the object through
     * a record of the member it acts for.
     * @throws UploadRejectedException if the object lies in another bucket, is gone or is not a usable image
     */
    CheckedUploadImage inspectStoredImage(String bucket, String objectKey);

    /**
     * Writes a checked image as picture {@code pictureId} of a film, tagged pending: it expires by the media bucket's
     * lifecycle rule unless {@link #keepFilmPicture} follows within the day. Writes no database row. Call it outside
     * any transaction.
     * @throws org.springframework.transaction.IllegalTransactionStateException if a transaction is active
     */
    void putFilmPicture(UUID pictureId, CheckedUploadImage image);

    /**
     * Keeps a film's picture or own music for good and registers it as an asset of {@code ownerId}; doing it again
     * changes nothing.
     * @return false when the file is not in the store (any more)
     */
    boolean keepFilmPicture(UUID ownerId, UUID pictureId);

    /**
     * Marks a film's picture or own music pending again, so that the lifecycle rule expires it: for one no film uses.
     * Does nothing for one that is gone.
     */
    void releaseFilmPicture(UUID pictureId);

    /**
     * A film's picture as it was stored.
     * @throws UploadRejectedException if it is gone
     */
    CheckedUploadImage readFilmPicture(UUID pictureId);

    /** A kept picture or own music of a film of {@code ownerId}, ready to be copied into a run; else empty. */
    Optional<MediaAssetInput> filmPicture(UUID ownerId, UUID pictureId);

    /**
     * Checks an owner-scoped run upload as a sound (type, size, first bytes) without registering or copying it.
     * @throws UploadRejectedException if it is gone or no sound file that a run may start with
     */
    void inspectRunSound(UUID ownerId, UUID uploadId);

    /**
     * Copies such an upload as music {@code musicId} of a film, tagged pending like {@link #putFilmPicture}, and checks
     * the copy, since the upload's URL can still rewrite the upload. It lies beside the film's pictures: keep, find
     * and release it like them. Writes no database row. Call it outside any transaction.
     * @throws UploadRejectedException if the upload is gone or the copy is no sound
     * @throws org.springframework.transaction.IllegalTransactionStateException if a transaction is active
     */
    void copyFilmMusic(UUID ownerId, UUID uploadId, UUID musicId);

    /**
     * Whether a run of {@code ownerId} can be given this music. False when it was not kept for that owner, is gone or
     * no sound, or when the store denies reading it; a store that cannot be asked throws.
     */
    boolean hasFilmMusic(UUID ownerId, UUID musicId);

    /**
     * Copies already owner-verified assets into {@code runs/<runId>/inputs/<bindingKey>} of the media bucket,
     * for a run that does not exist yet: call it outside any transaction, before the run's own opens, since a
     * video copy can take minutes. The uploads bucket expires objects after a day while an approval may wait far
     * longer, and an upload URL can rewrite its object, so the worker reads only the copy. With the content check
     * on, the first bytes of each copy must match its kind. Copies of a start that fails later are not deleted;
     * the media bucket's run-input lifecycle rule expires them. An image is not copied server-side: it is
     * read, checked (format, pixel cap) and written back without its metadata, whatever the content check says.
     * @return the inputs, each pointing at its copy in the media bucket
     * @throws UploadRejectedException on field {@code uploadId} for the single media upload, {@code uploadIds}
     *         otherwise, if an upload vanished before it was copied; on field {@code uploadId} if a copy's
     *         content is not its kind; on field {@code uploadIds} if an image is not the image it was declared
     *         as or has more than 25 million pixels
     * @throws org.springframework.transaction.IllegalTransactionStateException if a transaction is active
     */
    List<MediaAssetInput> copyRunInputs(UUID runId, List<MediaAssetInput> inputs);

    /** Copies Ad Video images and refuses duplicate original bytes across their binding keys. */
    List<MediaAssetInput> copyDistinctImageRunInputs(UUID runId, List<MediaAssetInput> inputs);

    /**
     * Uploads a built-in server-side preset image (JPEG) under {@code runs/<runId>/inputs/<bindingKey>} with
     * run-input retention, without writing any database rows yet. Call outside any transaction; register it
     * via {@link #replaceRunInputBinding} inside the committing transaction so failed/raced starts leave no
     * orphan asset rows.
     */
    default MediaJobInput putRunInputImageObject(UUID runId, String bindingKey, byte[] jpegBytes) {
        throw new UnsupportedOperationException("putRunInputImageObject is not implemented");
    }

    /**
     * Uploads a versioned JPEG run input object under a unique key below {@code runs/<runId>/inputs/} with
     * run-input retention, without writing any database rows yet. Call outside any transaction; register it
     * via {@link #replaceRunInputBinding} inside the committing transaction so failed/raced requests leave no
     * orphan asset rows.
     */
    default MediaJobInput putRunInputImageObject(UUID runId, String bindingKey, int attempt, byte[] jpegBytes) {
        throw new UnsupportedOperationException("putRunInputImageObject is not implemented");
    }

    /**
     * Registers a previously uploaded run input object as a {@code media_asset} and updates (or adds) the
     * run's binding for {@code storedObject.key()} inside the caller's transaction.
     */
    default MediaAssetInput replaceRunInputBinding(UUID runId, UUID ownerId, MediaJobInput storedObject, long bytes) {
        throw new UnsupportedOperationException("replaceRunInputBinding is not implemented");
    }

    /**
     * Snapshots the copies {@link #copyRunInputs} made for {@code runId} against that run, in the caller's
     * transaction, once the run is saved.
     * @throws IllegalArgumentException if an input is not a copy under {@code runs/<runId>/inputs/} of the media bucket
     */
    void bindRunInputs(UUID runId, List<MediaAssetInput> copies);

    /**
     * The inputs {@code runId} was bound to, in binding order, each pointing at its copy under
     * {@code runs/<runId>/inputs/} of the media bucket; empty when the run bound none. Feed them to
     * {@link #copyRunInputs} to give another run its own copies.
     */
    List<MediaAssetInput> boundRunInputs(UUID runId);

    /**
     * Copies stored step outputs of run {@code fromRunId}, step {@code stepOrder}, server-side and keeping the
     * source tags, to {@code runs/<toRunId>/steps/<stepOrder>/attempts/1/<name>} of the same bucket; a source's
     * {@code attempts/<n>/} segment is dropped from the name. Call it outside any transaction: a copy can take minutes.
     * @return the outputs as stored under the new run, name, type, size and meta unchanged
     * @throws IllegalArgumentException if an output is not an object below {@code runs/<fromRunId>/steps/<stepOrder>/};
     *         nothing is copied
     * @throws UploadRejectedException if a source object is gone
     * @throws org.springframework.transaction.IllegalTransactionStateException if a transaction is active
     */
    List<MediaOutput> copyStepOutputs(UUID fromRunId, UUID toRunId, int stepOrder, List<MediaOutput> outputs);

    /**
     * Whether every input {@code runId} was bound to is still in the media bucket (its lifecycle rule expires
     * run inputs); true when the run bound none. Stops at the first missing copy.
     */
    boolean runInputsStored(UUID runId);

    /**
     * Keeps owner-verified image uploads as attachments at {@code <keyPrefix>/1..N} of the media bucket. Each
     * image is read, checked (format, pixel cap) and written without its metadata, tagged pending; all are
     * re-tagged kept only once every copy passed, and a refused copy expires by the media bucket's lifecycle
     * rule. Call it outside any transaction.
     * @return the kept copies, each with the size of the stored (stripped) bytes
     * @throws UploadRejectedException on field {@code uploadIds} if an upload is not an image, is larger than
     *         {@code maxBytes} (checked before any read), vanished, is not the image it was declared as, or has
     *         more than 25 million pixels
     * @throws IllegalArgumentException if {@code keyPrefix} is not under {@code support/} or
     *         {@code workflow-review/}, or there are not 1-10 inputs
     * @throws org.springframework.transaction.IllegalTransactionStateException if a transaction is active
     */
    List<StoredAttachment> keepAttachments(String keyPrefix, List<MediaAssetInput> inputs, long maxBytes);

    /**
     * Re-tags kept attachments pending again, so the media bucket's lifecycle rule expires them: for copies whose
     * request or message was never saved. Tries every object, then rethrows the first failure.
     * @throws IllegalArgumentException if an attachment is not under {@code support/} or
     *         {@code workflow-review/} of the media bucket
     */
    void releaseAttachments(List<StoredAttachment> attachments);

    /** The most uploads a member's run is bound to, and the most files a server-made run is given. */
    int MAX_BOUND_INPUTS = 10;
    int MAX_RUN_SOURCES = 256;

    /**
     * The registered asset of {@code ownerId} stored at {@code bucket}/{@code objectKey}, ready to be copied into
     * another run, or empty when the object is not an asset of that owner.
     */
    Optional<MediaAssetInput> outputAsset(UUID ownerId, String bucket, String objectKey);

    /** {@link #copyRunInputs} for a run the server makes, which may be given up to {@link #MAX_RUN_SOURCES} files. */
    List<MediaAssetInput> copyRunSources(UUID runId, List<MediaAssetInput> inputs);

    /** {@link #bindRunInputs} for the copies of {@link #copyRunSources}. */
    void bindRunSources(UUID runId, List<MediaAssetInput> copies);

    /** Where the product's own sounds lie in the media bucket. Only the server ever names a file there. */
    String STOCK_SOUND_PREFIX = "content/film-music/";

    /** A sound of the product copied into a run's inputs, not registered yet. */
    record StockSound(MediaJobInput input, long bytes) {
    }

    /**
     * Whether the sound at {@code key} can be had. False when the store says that there is no such file, or denies
     * reading it; a store that cannot be asked throws.
     *
     * @throws IllegalArgumentException if {@code key} is not below {@link #STOCK_SOUND_PREFIX}
     */
    default boolean hasStockSound(String key) {
        throw new UnsupportedOperationException("hasStockSound is not implemented");
    }

    /**
     * Copies the sound at {@code key} under {@code runs/<runId>/inputs/<bindingKey>} with run-input retention,
     * without writing any database rows. Call outside any transaction.
     *
     * @throws IllegalArgumentException if {@code key} is not below {@link #STOCK_SOUND_PREFIX}
     */
    default StockSound copyStockSound(UUID runId, String bindingKey, String key) {
        throw new UnsupportedOperationException("copyStockSound is not implemented");
    }

    /**
     * Registers such a copy as an asset of {@code ownerId}, so that it is bound to the run like its other inputs.
     * Call inside the transaction that creates the run, so that a failed start leaves no row.
     */
    default MediaAssetInput registerStockSound(UUID ownerId, StockSound sound) {
        throw new UnsupportedOperationException("registerStockSound is not implemented");
    }

    /**
     * Keeps {@code ownerId}'s upload {@code uploadId}, granted for {@link UploadPurpose#CONTENT_MEDIA}, at
     * {@code content/<mediaId>} of the media bucket and registers it as an asset. An image is read, checked
     * (format, pixel cap) and written without its metadata; a video is copied server-side. The copy is tagged
     * pending, its first bytes are checked against its kind (when the content check is on), and only then is it
     * re-tagged kept; a refused copy expires by the media bucket's lifecycle rule. An upload granted for another
     * purpose or owner is not found. Call it outside any transaction.
     * @return the kept copy, with the size of the stored bytes
     * @throws UploadRejectedException on field {@code uploadId} if the upload is missing, of a type or size the
     *         purpose does not accept, not the type it was declared as, or an image of more than 25 million pixels
     * @throws org.springframework.transaction.IllegalTransactionStateException if a transaction is active
     */
    StoredContentMedia keepContentMedia(UUID ownerId, UUID uploadId, UUID mediaId);

    /**
     * Re-tags a kept content copy pending again, so the media bucket's lifecycle rule expires it: for a copy
     * whose library row was never saved.
     * @throws IllegalArgumentException if {@code media} is not under {@code content/} of the media bucket
     */
    void releaseContentMedia(StoredContentMedia media);

    /**
     * Keeps the owner's {@link UploadPurpose#LIBRARY_ASSET} upload {@code uploadId} at
     * {@code drive/<spaceId>/<assetId>} of the media bucket, tagged pending: an image is read, checked (format,
     * pixel cap) and written without its metadata, any other kind is copied server-side. The copy is always
     * checked against the type its upload was granted for, whatever the content-check switch says. Confirm and
     * release it with {@link #confirmDriveFile} and {@link #releaseDriveFile}. Call it outside any transaction.
     * @return the kept copy; its kind is {@code video}, {@code audio}, {@code image} or {@code document}
     * @throws UploadRejectedException on field {@code uploadId} if the upload is missing, of another purpose or
     *         owner, too large, over the pixel cap or not the type it was declared as
     * @throws MediaStoreUnavailableException if media is switched off or the object store does not answer
     * @throws org.springframework.transaction.IllegalTransactionStateException if a transaction is active
     */
    StoredDriveFile keepLibraryFile(UUID ownerId, UUID uploadId, UUID spaceId, UUID assetId);

    /**
     * Keeps a pending Drive file for good, so the media bucket's lifecycle rule no longer expires it.
     * @throws IllegalArgumentException if {@code file} is not under {@code drive/} of the media bucket
     */
    void confirmDriveFile(StoredDriveFile file);

    /**
     * Marks a Drive file pending again, so the media bucket's lifecycle rule expires it: for a copy whose asset
     * was never saved or has been deleted.
     * @throws IllegalArgumentException if {@code file} is not under {@code drive/} of the media bucket
     */
    void releaseDriveFile(StoredDriveFile file);

    /**
     * Keeps a member's profile-image upload (granted under {@link UploadPurpose#PROFILE_IMAGE}) at
     * {@code targetKey} of the media bucket. The image is read, checked (format, pixel cap) and written without
     * its metadata, tagged to expire; it stays so until {@link #confirmProfileImages} retags it, so a copy whose
     * caller never saved it vanishes by the bucket's lifecycle rule. Call it outside any transaction.
     * @return the kept copy with the pixel size read from its header and the size of the stored (stripped) bytes
     * @throws UploadRejectedException on field {@code uploadId} if the upload is missing, not the owner's, or not
     *         a png, jpg or webp within the size cap; on field {@code uploadIds} if the bytes are not the image
     *         they were declared as, exceed the cap since the grant, or have more than 25 million pixels
     * @throws IllegalArgumentException if {@code targetKey} is not an object name under {@code profile/}
     * @throws org.springframework.transaction.IllegalTransactionStateException if a transaction is active
     */
    KeptImage keepProfileImage(UUID ownerId, UUID uploadId, String targetKey);

    /**
     * Retags kept profile images as permanent. Call it only after the database write that records them has
     * committed. Tries every object, then rethrows the first failure.
     * @throws IllegalArgumentException if a key is not an object name under {@code profile/}; nothing is retagged
     */
    void confirmProfileImages(List<String> objectKeys);

    /**
     * Retags profile images so the media bucket's lifecycle rule expires them: for copies whose record was never
     * saved, or whose history entry was dropped. Tries every object, then rethrows the first failure.
     * @throws IllegalArgumentException if a key is not an object name under {@code profile/}; nothing is retagged
     */
    void releaseProfileImages(List<String> objectKeys);

    /**
     * The inputs bound to {@code runId} in start order, each with a signed URL to the run's own copy under
     * {@code runs/<runId>/inputs/}. The caller must have verified that the run belongs to the reader. A run
     * with no bound input yields an empty list.
     */
    List<RunInput> runInputs(UUID runId);

    /**
     * Registers worker outputs accepted for the current step attempt. The caller must invoke this only after
     * winning the workflow completion CAS and inside the same transaction.
     */
    void registerOutputs(UUID ownerId, UUID runId, UUID runStepId, int stepOrder, short attempt,
            List<MediaOutput> outputs);

    /**
     * A time-limited GET of the stored output {@code bucket}/{@code key} that the browser saves as
     * {@code fileName}. Only objects in the media bucket are ever signed for download.
     * @throws IllegalArgumentException if {@code bucket} is not the media bucket, or {@code fileName} is not a
     *         plain server-chosen file name
     */
    MediaDownload presignedGet(String bucket, String key, String fileName);

    /**
     * The bytes of the stored output {@code bucket}/{@code key} as a stream the caller must close. Only objects in
     * the media bucket are ever read.
     * @throws IllegalArgumentException if {@code bucket} is not the media bucket
     * @throws MediaStoreUnavailableException if the store does not open the object, as a
     *         {@link MediaObjectMissingException} when it says there is none
     */
    InputStream openDownloadable(String bucket, String key);

    /**
     * Stores {@code bytes} as object {@code name} of step {@code stepOrder} of run {@code runId}, at
     * {@code runs/{runId}/steps/{stepOrder}/{name}} in the uploads bucket — the only bucket the server
     * writes; its lifecycle expires the object, and it is never signed for download. Writing the same
     * step and name again overwrites the object.
     * @return the object as a step records it, like an output the worker wrote
     * @throws IllegalArgumentException if {@code name} is not a plain server-chosen file name; nothing is written
     * @throws MediaStoreUnavailableException if the store does not take the write
     */
    MediaOutput putRunObject(UUID runId, int stepOrder, String name, String mime, byte[] bytes);

    /**
     * Stores {@code bytes} as object {@code name} of attempt {@code attempt} of step {@code stepOrder} of run
     * {@code runId}, at {@code runs/{runId}/steps/{stepOrder}/attempts/{attempt}/{name}} in the media bucket, kept
     * like a worker output so {@link #registerOutputs} can register it and the owner can download it. Each attempt
     * has its own keys, so a retry never overwrites an earlier attempt's object.
     * @return the object as a step records it, like an output the worker wrote
     * @throws IllegalArgumentException if {@code name} is not a plain server-chosen file name, {@code attempt} is
     *         below 1 or {@code bytes} is empty; nothing is written
     * @throws MediaStoreUnavailableException if the store does not take the write
     */
    MediaOutput putStepOutput(UUID runId, int stepOrder, int attempt, String name, String mime, byte[] bytes);

    /**
     * Copies {@code source}, an object of run {@code runId} in the media bucket, server-side to object {@code name}
     * of step {@code stepOrder} at {@code runs/{runId}/steps/{stepOrder}/attempts/1/{name}}, kept like a worker
     * output; the result carries the copy's type and size. A retry of the step overwrites the same object.
     * @throws IllegalArgumentException if {@code source} is outside {@code runs/<runId>/} of the media bucket or
     *         {@code name} is not a plain file name; nothing is copied
     * @throws UploadRejectedException if {@code source} is gone
     * @throws MediaStoreUnavailableException if the store does not take the copy or cannot describe it
     */
    MediaOutput copyRunObject(UUID runId, int stepOrder, MediaJobInput source, String name);
}
