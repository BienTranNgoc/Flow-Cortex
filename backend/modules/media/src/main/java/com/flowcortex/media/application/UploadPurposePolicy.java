package com.flowcortex.media.application;

import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.LocalizedMessage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The only arbiter of what an upload may be for each {@link UploadPurpose}: accepted extensions, per-kind
 * size cap and object-key prefix. Pure: it reads nothing but the configured run-input limits.
 */
final class UploadPurposePolicy {

    static final String SUPPORT_ATTACHMENT_PREFIX = "support-attachment/";
    static final String DRIVE_ITEM_PREFIX = "drive-item/";
    static final String PROFILE_IMAGE_PREFIX = "profile-image/";
    static final String REVIEW_IMAGE_PREFIX = "review-image/";
    static final String CONTENT_MEDIA_PREFIX = "content-media/";
    static final String LIBRARY_ASSET_PREFIX = "library-asset/";

    private static final long MEGABYTE = 1024L * 1024;
    /** Insertion order is the order formats are listed to the member. */
    private static final Map<String, String> SUPPORT_MIME_TYPES = supportMimeTypes();
    private static final Map<String, String> LIBRARY_MIME_TYPES = libraryMimeTypes();

    /** What a granted upload may be: its canonical content type, kind and the byte cap of that kind. */
    record Allowed(String contentType, String kind, long maxBytes) {
    }

    private final MediaProperties.Upload upload;

    UploadPurposePolicy(MediaProperties.Upload upload) {
        this.upload = upload;
    }

    private static Map<String, String> supportMimeTypes() {
        Map<String, String> types = new LinkedHashMap<>();
        types.put("png", "image/png");
        types.put("jpg", "image/jpeg");
        types.put("jpeg", "image/jpeg");
        types.put("webp", "image/webp");
        return Collections.unmodifiableMap(types);
    }

    /** Fixed rather than configured: documents are read after upload, and every browser shows the rest. */
    private static Map<String, String> libraryMimeTypes() {
        Map<String, String> types = new LinkedHashMap<>(SUPPORT_MIME_TYPES);
        types.put("mp4", "video/mp4");
        types.put("mov", "video/quicktime");
        types.put("mp3", "audio/mpeg");
        types.put("wav", "audio/wav");
        types.put("m4a", "audio/mp4");
        types.put("pdf", MediaProperties.Upload.DOCUMENT_MIME_TYPES.get("pdf"));
        types.put("docx", MediaProperties.Upload.DOCUMENT_MIME_TYPES.get("docx"));
        types.put("pptx", MediaProperties.Upload.PPTX_MIME_TYPE);
        return Collections.unmodifiableMap(types);
    }

    /**
     * @throws UploadRejectedException on field {@code fileName} for an extension outside the purpose's table, on
     *         field {@code size} for a size below one byte or over the cap of the extension's kind
     */
    Allowed grant(UploadPurpose purpose, String fileName, long size) {
        String contentType = mimeTypes(purpose).get(extensionOf(fileName));
        if (contentType == null) {
            throw new UploadRejectedException("fileName", typeDetail(purpose));
        }
        String kind = MediaProperties.Upload.kindOf(contentType);
        long cap = maxBytes(purpose, kind);
        if (size < 1 || size > cap) {
            throw new UploadRejectedException("size", sizeDetail(purpose, kind, cap));
        }
        return new Allowed(contentType, kind, cap);
    }

    String objectKey(UploadPurpose purpose, UUID ownerId, UUID uploadId) {
        String prefix = switch (purpose) {
            case RUN_INPUT -> "";
            case SUPPORT_ATTACHMENT -> SUPPORT_ATTACHMENT_PREFIX;
            case DRIVE_ITEM -> DRIVE_ITEM_PREFIX;
            case PROFILE_IMAGE -> PROFILE_IMAGE_PREFIX;
            case REVIEW_IMAGE -> REVIEW_IMAGE_PREFIX;
            case CONTENT_MEDIA -> CONTENT_MEDIA_PREFIX;
            case LIBRARY_ASSET -> LIBRARY_ASSET_PREFIX;
        };
        return prefix + ownerId + "/" + uploadId;
    }

    /** The size cap of {@code kind} under {@code purpose}, or 0 for a kind the purpose never accepts. */
    long maxBytes(UploadPurpose purpose, String kind) {
        return switch (purpose) {
            case RUN_INPUT, LIBRARY_ASSET -> MediaProperties.Upload.DOCUMENT.equals(kind)
                    ? MediaProperties.Upload.DOCUMENT_MAX_BYTES : upload.maxBytesOf(kind);
            case DRIVE_ITEM -> upload.maxBytesOf(kind);
            case SUPPORT_ATTACHMENT -> "image".equals(kind) ? UploadPurpose.SUPPORT_ATTACHMENT_MAX_BYTES : 0L;
            case PROFILE_IMAGE -> "image".equals(kind) ? upload.maxBytesOf(kind) : 0L;
            case REVIEW_IMAGE -> "image".equals(kind) ? UploadPurpose.REVIEW_IMAGE_MAX_BYTES : 0L;
            case CONTENT_MEDIA -> switch (kind) {
                case "image" -> upload.maxImageBytes();
                case "video" -> upload.maxVideoBytes();
                default -> 0L;
            };
        };
    }

    /** The refusal for a stored object of {@code kind} that is empty or over the purpose's cap for that kind. */
    LocalizedMessage sizeDetail(UploadPurpose purpose, String kind) {
        return sizeDetail(purpose, kind, maxBytes(purpose, kind));
    }

    /** Extension to canonical content type, in the order formats are listed to the member. */
    Map<String, String> mimeTypes(UploadPurpose purpose) {
        return switch (purpose) {
            case RUN_INPUT -> runInputMimeTypes();
            case DRIVE_ITEM -> upload.mimeTypes();
            case SUPPORT_ATTACHMENT, PROFILE_IMAGE, REVIEW_IMAGE -> SUPPORT_MIME_TYPES;
            case CONTENT_MEDIA -> contentMediaMimeTypes();
            case LIBRARY_ASSET -> LIBRARY_MIME_TYPES;
        };
    }

    private Map<String, String> runInputMimeTypes() {
        Map<String, String> types = new LinkedHashMap<>(upload.mimeTypes());
        types.putAll(MediaProperties.Upload.DOCUMENT_MIME_TYPES);
        return Collections.unmodifiableMap(types);
    }

    /** The configured product-image types, then MP4 and WebM, the only videos every browser plays. */
    private Map<String, String> contentMediaMimeTypes() {
        Map<String, String> types = new LinkedHashMap<>();
        Map<String, String> configured = upload.mimeTypes();
        upload.productImageExtensions().forEach(extension -> types.put(extension, configured.get(extension)));
        types.put("mp4", "video/mp4");
        types.put("webm", "video/webm");
        return Collections.unmodifiableMap(types);
    }

    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private LocalizedMessage typeDetail(UploadPurpose purpose) {
        List<String> extensions = new ArrayList<>();
        if (purpose == UploadPurpose.RUN_INPUT || purpose == UploadPurpose.DRIVE_ITEM) {
            extensions.addAll(upload.mediaExtensions());
            extensions.addAll(upload.productImageExtensions());
            if (purpose == UploadPurpose.RUN_INPUT) {
                extensions.addAll(MediaProperties.Upload.DOCUMENT_MIME_TYPES.keySet());
            }
        } else {
            extensions.addAll(mimeTypes(purpose).keySet());
        }
        List<String> dotted = extensions.stream().map(e -> "." + e).toList();
        return dotted.size() == 1
                ? new LocalizedMessage("upload.typeOne", dotted.getFirst())
                : new LocalizedMessage("upload.typeMany",
                        String.join(", ", dotted.subList(0, dotted.size() - 1)), dotted.getLast());
    }

    /** The extensions {@code purpose} accepts for {@code kind}, as the member is told them: {@code .mp4, .webm}. */
    String formats(UploadPurpose purpose, String kind) {
        List<String> extensions = switch (purpose) {
            case RUN_INPUT, DRIVE_ITEM -> MediaProperties.Upload.DOCUMENT.equals(kind)
                    ? List.copyOf(MediaProperties.Upload.DOCUMENT_MIME_TYPES.keySet()) : upload.extensionsOf(kind);
            case SUPPORT_ATTACHMENT, PROFILE_IMAGE, REVIEW_IMAGE -> List.copyOf(SUPPORT_MIME_TYPES.keySet());
            case CONTENT_MEDIA, LIBRARY_ASSET -> mimeTypes(purpose).entrySet().stream()
                    .filter(entry -> MediaProperties.Upload.kindOf(entry.getValue()).equals(kind))
                    .map(Map.Entry::getKey)
                    .toList();
        };
        return String.join(", ", extensions.stream().map(e -> "." + e).toList());
    }

    private LocalizedMessage sizeDetail(UploadPurpose purpose, String kind, long cap) {
        String formats = formats(purpose, kind);
        return cap % MEGABYTE == 0
                ? new LocalizedMessage("upload.sizeMegabytes", cap / MEGABYTE, formats)
                : new LocalizedMessage("upload.sizeBytes", cap, formats);
    }
}
