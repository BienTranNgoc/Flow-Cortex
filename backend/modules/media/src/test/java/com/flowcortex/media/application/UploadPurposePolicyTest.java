package com.flowcortex.media.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.media.api.UploadRejectedException;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UploadPurposePolicyTest {

    private static final long VIDEO_CAP = 524_288_000L;
    private static final long AUDIO_CAP = 104_857_600L;
    private static final long IMAGE_CAP = 10_485_760L;
    private static final long SUPPORT_CAP = 5_242_880L;

    private final UploadPurposePolicy policy = new UploadPurposePolicy(new MediaProperties.Upload(
            VIDEO_CAP, AUDIO_CAP, IMAGE_CAP,
            List.of("mp4", "mov", "webm", "mkv", "m4a", "mp3", "wav"),
            List.of("jpg", "jpeg", "png", "webp"),
            Duration.ofMinutes(15), new MediaProperties.Upload.ContentCheck(true)));

    @Test
    void runInputAcceptsEveryConfiguredVideoAudioAndImageExtensionAtItsKindCap() {
        record Row(String file, String type, String kind, long cap) {
        }

        List<Row> rows = List.of(
                new Row("a.mp4", "video/mp4", "video", VIDEO_CAP),
                new Row("a.MOV", "video/quicktime", "video", VIDEO_CAP),
                new Row("a.webm", "video/webm", "video", VIDEO_CAP),
                new Row("a.mkv", "video/x-matroska", "video", VIDEO_CAP),
                new Row("a.m4a", "audio/mp4", "audio", AUDIO_CAP),
                new Row("a.mp3", "audio/mpeg", "audio", AUDIO_CAP),
                new Row("a.wav", "audio/wav", "audio", AUDIO_CAP),
                new Row("a.jpg", "image/jpeg", "image", IMAGE_CAP),
                new Row("a.jpeg", "image/jpeg", "image", IMAGE_CAP),
                new Row("a.png", "image/png", "image", IMAGE_CAP),
                new Row("a.webp", "image/webp", "image", IMAGE_CAP));

        for (Row row : rows) {
            UploadPurposePolicy.Allowed allowed = policy.grant(UploadPurpose.RUN_INPUT, row.file(), row.cap());
            assertThat(allowed.contentType()).as(row.file()).isEqualTo(row.type());
            assertThat(allowed.kind()).as(row.file()).isEqualTo(row.kind());
            assertThat(allowed.maxBytes()).as(row.file()).isEqualTo(row.cap());
            assertThat(policy.maxBytes(UploadPurpose.RUN_INPUT, row.kind())).isEqualTo(row.cap());
        }
    }

    @Test
    void aDocumentIsARunInputOfAtMost20MegabytesAndNothingElse() {
        long cap = 20L * 1024 * 1024;
        for (String fileName : List.of("a.pdf", "a.DOCX", "a.xlsx")) {
            assertThat(policy.grant(UploadPurpose.RUN_INPUT, fileName, cap).kind()).isEqualTo("document");
            assertThatThrownBy(() -> policy.grant(UploadPurpose.RUN_INPUT, fileName, cap + 1))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> assertThat(e.detail().args())
                            .containsExactly(20L, ".pdf, .docx, .xlsx"));
            assertThatThrownBy(() -> policy.grant(UploadPurpose.DRIVE_ITEM, fileName, 16L))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.field()).isEqualTo("fileName"));
        }
    }

    @Test
    void runInputRefusesOneByteOverTheKindCapOnSize() {
        assertThatThrownBy(() -> policy.grant(UploadPurpose.RUN_INPUT, "clip.mp4", VIDEO_CAP + 1))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.field()).isEqualTo("size");
                    assertThat(e.detail().code()).isEqualTo("upload.sizeMegabytes");
                    assertThat(e.detail().args()).containsExactly(500L, ".mp4, .mov, .webm, .mkv");
                });
        assertThatThrownBy(() -> policy.grant(UploadPurpose.RUN_INPUT, "photo.png", IMAGE_CAP + 1))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> assertThat(e.field()).isEqualTo("size"));
    }

    @Test
    void runInputRefusesAnExtensionOutsideTheTableOnFileName() {
        for (String fileName : List.of("notes.doc", "noextension", "trailing.")) {
            assertThatThrownBy(() -> policy.grant(UploadPurpose.RUN_INPUT, fileName, 16L))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).as(fileName).isEqualTo("fileName");
                        assertThat(e.detail().code()).isEqualTo("upload.typeMany");
                        assertThat(e.detail().args()[1]).isEqualTo(".xlsx");
                    });
        }
    }

    @Test
    void supportAttachmentAcceptsPngJpgJpegWebpExactlyAtFiveMegabytes() {
        for (String fileName : List.of("a.png", "a.JPG", "a.jpeg", "a.webp")) {
            UploadPurposePolicy.Allowed allowed = policy.grant(UploadPurpose.SUPPORT_ATTACHMENT, fileName, SUPPORT_CAP);
            assertThat(allowed.kind()).as(fileName).isEqualTo("image");
            assertThat(allowed.maxBytes()).isEqualTo(SUPPORT_CAP);
        }
        assertThat(policy.grant(UploadPurpose.SUPPORT_ATTACHMENT, "a.jpg", 1L).contentType()).isEqualTo("image/jpeg");
        assertThat(policy.maxBytes(UploadPurpose.SUPPORT_ATTACHMENT, "image")).isEqualTo(SUPPORT_CAP);
        assertThat(policy.maxBytes(UploadPurpose.SUPPORT_ATTACHMENT, "video")).isZero();
    }

    @Test
    void supportAttachmentRefusesAVideoOnFileNameAndFiveMegabytesPlusOneOnSize() {
        assertThatThrownBy(() -> policy.grant(UploadPurpose.SUPPORT_ATTACHMENT, "bao-cao.mp4", 2_097_152L))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.field()).isEqualTo("fileName");
                    assertThat(e.detail().code()).isEqualTo("upload.typeMany");
                });
        assertThatThrownBy(() -> policy.grant(UploadPurpose.SUPPORT_ATTACHMENT, "anh.jpg", SUPPORT_CAP + 1))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.field()).isEqualTo("size");
                    assertThat(e.detail().code()).isEqualTo("upload.sizeMegabytes");
                    assertThat(e.detail().args()[0]).isEqualTo(5L);
                });
    }

    @Test
    void contentMediaAcceptsTheProductImageTypesUpToTheImageCap() {
        for (String fileName : List.of("a.png", "a.JPG", "a.jpeg", "a.webp")) {
            UploadPurposePolicy.Allowed allowed = policy.grant(UploadPurpose.CONTENT_MEDIA, fileName, IMAGE_CAP);
            assertThat(allowed.kind()).as(fileName).isEqualTo("image");
            assertThat(allowed.maxBytes()).isEqualTo(IMAGE_CAP);
        }
        assertThat(policy.grant(UploadPurpose.CONTENT_MEDIA, "a.webp", 1L).contentType()).isEqualTo("image/webp");
        assertThat(policy.maxBytes(UploadPurpose.CONTENT_MEDIA, "image")).isEqualTo(IMAGE_CAP);
        assertThatThrownBy(() -> policy.grant(UploadPurpose.CONTENT_MEDIA, "a.png", IMAGE_CAP + 1))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.field()).isEqualTo("size");
                    assertThat(e.detail().code()).isEqualTo("upload.sizeMegabytes");
                    assertThat(e.detail().args()).containsExactly(10L, ".jpg, .jpeg, .png, .webp");
                });
    }

    @Test
    void contentMediaAcceptsMp4AndWebmUpToTheVideoCap() {
        UploadPurposePolicy.Allowed mp4 = policy.grant(UploadPurpose.CONTENT_MEDIA, "a.MP4", VIDEO_CAP);
        assertThat(mp4.contentType()).isEqualTo("video/mp4");
        assertThat(mp4.kind()).isEqualTo("video");
        assertThat(mp4.maxBytes()).isEqualTo(VIDEO_CAP);
        assertThat(policy.grant(UploadPurpose.CONTENT_MEDIA, "a.webm", VIDEO_CAP).contentType())
                .isEqualTo("video/webm");
        assertThat(policy.maxBytes(UploadPurpose.CONTENT_MEDIA, "video")).isEqualTo(VIDEO_CAP);
        assertThat(policy.maxBytes(UploadPurpose.CONTENT_MEDIA, "audio")).isZero();
        assertThatThrownBy(() -> policy.grant(UploadPurpose.CONTENT_MEDIA, "a.mp4", VIDEO_CAP + 1))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.field()).isEqualTo("size");
                    assertThat(e.detail().args()).containsExactly(500L, ".mp4, .webm");
                });
    }

    @Test
    void contentMediaRefusesMovPdfAndAudio() {
        for (String fileName : List.of("clip.mov", "clip.mkv", "notes.pdf", "song.mp3", "voice.m4a", "noextension")) {
            assertThatThrownBy(() -> policy.grant(UploadPurpose.CONTENT_MEDIA, fileName, 16L))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).as(fileName).isEqualTo("fileName");
                        assertThat(e.detail().code()).isEqualTo("upload.typeMany");
                        assertThat(e.detail().args()).containsExactly(".jpg, .jpeg, .png, .webp, .mp4", ".webm");
                    });
        }
    }

    @Test
    void contentMediaKeysAreUnderContentMedia() {
        UUID owner = UUID.randomUUID();
        UUID upload = UUID.randomUUID();

        assertThat(policy.objectKey(UploadPurpose.CONTENT_MEDIA, owner, upload))
                .isEqualTo("content-media/" + owner + "/" + upload);
    }

    @Test
    void driveItemAcceptsEveryRunInputKindButDocumentsAtItsCapUnderTheDriveItemPrefix() {
        record Row(String file, String type, String kind, long cap) {
        }

        List<Row> rows = List.of(
                new Row("a.mp4", "video/mp4", "video", VIDEO_CAP),
                new Row("a.mkv", "video/x-matroska", "video", VIDEO_CAP),
                new Row("a.m4a", "audio/mp4", "audio", AUDIO_CAP),
                new Row("a.wav", "audio/wav", "audio", AUDIO_CAP),
                new Row("a.JPG", "image/jpeg", "image", IMAGE_CAP),
                new Row("a.png", "image/png", "image", IMAGE_CAP),
                new Row("a.webp", "image/webp", "image", IMAGE_CAP));

        for (Row row : rows) {
            UploadPurposePolicy.Allowed allowed = policy.grant(UploadPurpose.DRIVE_ITEM, row.file(), row.cap());
            assertThat(allowed.contentType()).as(row.file()).isEqualTo(row.type());
            assertThat(allowed.kind()).as(row.file()).isEqualTo(row.kind());
            assertThat(allowed.maxBytes()).as(row.file()).isEqualTo(row.cap());
            assertThat(policy.maxBytes(UploadPurpose.DRIVE_ITEM, row.kind())).isEqualTo(row.cap());
        }
        Map<String, String> runInputs = new HashMap<>(policy.mimeTypes(UploadPurpose.RUN_INPUT));
        runInputs.keySet().removeAll(List.of("pdf", "docx", "xlsx"));
        assertThat(policy.mimeTypes(UploadPurpose.DRIVE_ITEM)).isEqualTo(runInputs);
        UUID owner = UUID.randomUUID();
        UUID upload = UUID.randomUUID();
        assertThat(policy.objectKey(UploadPurpose.DRIVE_ITEM, owner, upload))
                .isEqualTo("drive-item/" + owner + "/" + upload);
    }

    @Test
    void driveItemRefusesOneByteOverTheKindCap() {
        for (String[] row : new String[][] {{"clip.mp4", "video"}, {"voice.mp3", "audio"}, {"logo.png", "image"}}) {
            long cap = policy.maxBytes(UploadPurpose.DRIVE_ITEM, row[1]);
            assertThatThrownBy(() -> policy.grant(UploadPurpose.DRIVE_ITEM, row[0], cap + 1))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).as(row[0]).isEqualTo("size");
                        assertThat(e.detail().code()).isEqualTo("upload.sizeMegabytes");
                    });
        }
        assertThatThrownBy(() -> policy.grant(UploadPurpose.DRIVE_ITEM, "notes.pdf", 16L))
                .isInstanceOfSatisfying(UploadRejectedException.class,
                        e -> assertThat(e.field()).isEqualTo("fileName"));
    }

    @Test
    void runInputKeyIsOwnerSlashUploadAndSupportKeyCarriesItsPrefix() {
        UUID owner = UUID.randomUUID();
        UUID upload = UUID.randomUUID();

        assertThat(policy.objectKey(UploadPurpose.RUN_INPUT, owner, upload)).isEqualTo(owner + "/" + upload);
        assertThat(policy.objectKey(UploadPurpose.SUPPORT_ATTACHMENT, owner, upload))
                .isEqualTo("support-attachment/" + owner + "/" + upload);
    }

    @Test
    void profileImageAcceptsPngJpgJpegWebpUpToTenMegabytesAndRefusesGifAndOneByteMore() {
        for (String fileName : List.of("a.png", "a.JPG", "a.jpeg", "a.webp")) {
            UploadPurposePolicy.Allowed allowed = policy.grant(UploadPurpose.PROFILE_IMAGE, fileName, IMAGE_CAP);
            assertThat(allowed.kind()).as(fileName).isEqualTo("image");
            assertThat(allowed.maxBytes()).isEqualTo(IMAGE_CAP);
        }
        assertThatThrownBy(() -> policy.grant(UploadPurpose.PROFILE_IMAGE, "a.gif", 1L))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.field()).isEqualTo("fileName");
                    assertThat(e.detail().args()).containsExactly(".png, .jpg, .jpeg", ".webp");
                });
        assertThatThrownBy(() -> policy.grant(UploadPurpose.PROFILE_IMAGE, "a.png", IMAGE_CAP + 1))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.field()).isEqualTo("size");
                    assertThat(e.detail().args()[0]).isEqualTo(10L);
                });
        assertThat(policy.maxBytes(UploadPurpose.PROFILE_IMAGE, "video")).isZero();
    }

    @Test
    void profileImageKeyCarriesItsPrefix() {
        UUID owner = UUID.randomUUID();
        UUID upload = UUID.randomUUID();

        assertThat(policy.objectKey(UploadPurpose.PROFILE_IMAGE, owner, upload))
                .isEqualTo("profile-image/" + owner + "/" + upload);
    }

    @Test
    void reviewImageAcceptsPngJpgJpegWebpExactlyAtFiveMegabytesUnderItsOwnPrefix() {
        for (String fileName : List.of("a.png", "a.JPG", "a.jpeg", "a.webp")) {
            UploadPurposePolicy.Allowed allowed = policy.grant(UploadPurpose.REVIEW_IMAGE, fileName, SUPPORT_CAP);
            assertThat(allowed.kind()).as(fileName).isEqualTo("image");
            assertThat(allowed.maxBytes()).isEqualTo(SUPPORT_CAP);
        }
        assertThat(policy.maxBytes(UploadPurpose.REVIEW_IMAGE, "image")).isEqualTo(SUPPORT_CAP);
        assertThat(policy.maxBytes(UploadPurpose.REVIEW_IMAGE, "video")).isZero();
        UUID owner = UUID.randomUUID();
        UUID upload = UUID.randomUUID();
        assertThat(policy.objectKey(UploadPurpose.REVIEW_IMAGE, owner, upload))
                .isEqualTo("review-image/" + owner + "/" + upload);
    }

    @Test
    void reviewImageRefusesAVideoOnFileNameAndOneByteOverOnSize() {
        assertThatThrownBy(() -> policy.grant(UploadPurpose.REVIEW_IMAGE, "clip.mp4", 2_097_152L))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.field()).isEqualTo("fileName");
                    assertThat(e.detail().code()).isEqualTo("upload.typeMany");
                });
        assertThatThrownBy(() -> policy.grant(UploadPurpose.REVIEW_IMAGE, "anh.jpg", SUPPORT_CAP + 1))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.field()).isEqualTo("size");
                    assertThat(e.detail().code()).isEqualTo("upload.sizeMegabytes");
                    assertThat(e.detail().args()[0]).isEqualTo(5L);
                });
    }

    @Test
    void reviewImageTypeSentenceListsOnlyPngJpgJpegWebp() {
        assertThatThrownBy(() -> policy.grant(UploadPurpose.REVIEW_IMAGE, "clip.mp4", 10L))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                    assertThat(e.detail().args()[0]).isEqualTo(".png, .jpg, .jpeg");
                    assertThat(e.detail().args()[1]).isEqualTo(".webp");
                });
        assertThatThrownBy(() -> policy.grant(UploadPurpose.REVIEW_IMAGE, "a.png", SUPPORT_CAP + 1))
                .isInstanceOfSatisfying(UploadRejectedException.class,
                        e -> assertThat(e.detail().args()[1]).isEqualTo(".png, .jpg, .jpeg, .webp"));
    }

    @Test
    void libraryAcceptsItsFixedTypeTableAtEachCapAndRefusesOneByteMore() {
        record Row(String file, String type, String kind, long cap) {
        }

        long documentCap = 20L * 1024 * 1024;
        List<Row> rows = List.of(
                new Row("a.jpg", "image/jpeg", "image", IMAGE_CAP),
                new Row("a.JPEG", "image/jpeg", "image", IMAGE_CAP),
                new Row("a.png", "image/png", "image", IMAGE_CAP),
                new Row("a.webp", "image/webp", "image", IMAGE_CAP),
                new Row("a.mp4", "video/mp4", "video", VIDEO_CAP),
                new Row("a.mov", "video/quicktime", "video", VIDEO_CAP),
                new Row("a.mp3", "audio/mpeg", "audio", AUDIO_CAP),
                new Row("a.wav", "audio/wav", "audio", AUDIO_CAP),
                new Row("a.m4a", "audio/mp4", "audio", AUDIO_CAP),
                new Row("a.pdf", "application/pdf", "document", documentCap),
                new Row("a.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "document", documentCap),
                new Row("a.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                        "document", documentCap));

        assertThat(policy.mimeTypes(UploadPurpose.LIBRARY_ASSET)).containsOnlyKeys("jpg", "jpeg", "png", "webp",
                "mp4", "mov", "mp3", "wav", "m4a", "pdf", "docx", "pptx");
        for (Row row : rows) {
            UploadPurposePolicy.Allowed allowed = policy.grant(UploadPurpose.LIBRARY_ASSET, row.file(), row.cap());
            assertThat(allowed.contentType()).as(row.file()).isEqualTo(row.type());
            assertThat(allowed.kind()).as(row.file()).isEqualTo(row.kind());
            assertThat(allowed.maxBytes()).as(row.file()).isEqualTo(row.cap());
            assertThatThrownBy(() -> policy.grant(UploadPurpose.LIBRARY_ASSET, row.file(), row.cap() + 1))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).as(row.file()).isEqualTo("size");
                        assertThat(e.detail().args()[0]).isEqualTo(row.cap() / (1024 * 1024));
                    });
            assertThatThrownBy(() -> policy.grant(UploadPurpose.LIBRARY_ASSET, row.file(), 0L))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.field()).isEqualTo("size"));
        }
        UUID owner = UUID.randomUUID();
        UUID upload = UUID.randomUUID();
        assertThat(policy.objectKey(UploadPurpose.LIBRARY_ASSET, owner, upload))
                .isEqualTo("library-asset/" + owner + "/" + upload);
    }

    @Test
    void libraryRefusesHtmlSpreadsheetsAndWebmNamingWhatItTakes() {
        for (String fileName : List.of("trang.html", "bang-gia.xlsx", "clip.webm", "clip.mkv", "noextension")) {
            assertThatThrownBy(() -> policy.grant(UploadPurpose.LIBRARY_ASSET, fileName, 16L))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).as(fileName).isEqualTo("fileName");
                        assertThat(e.detail().code()).isEqualTo("upload.typeMany");
                        assertThat(e.detail().args()[1]).isEqualTo(".pptx");
                    });
        }
    }

    @Test
    void runInputsStillRefusePresentations() {
        assertThatThrownBy(() -> policy.grant(UploadPurpose.RUN_INPUT, "slides.pptx", 16L))
                .isInstanceOfSatisfying(UploadRejectedException.class,
                        e -> assertThat(e.field()).isEqualTo("fileName"));
    }

    @Test
    void noPurposeAcceptsASizeBelowOneByte() {
        for (UploadPurpose purpose : UploadPurpose.values()) {
            for (long size : new long[] {0L, -1L}) {
                assertThatThrownBy(() -> policy.grant(purpose, "a.png", size))
                        .isInstanceOfSatisfying(UploadRejectedException.class,
                                e -> assertThat(e.field()).isEqualTo("size"));
            }
        }
    }
}
