package com.flowcortex.workflow.application;

import java.util.Map;
import java.util.Optional;

/**
 * What an image is, judged by its first bytes only: the name a file carries and the type a vendor or a store
 * reports are not trusted. Only PNG, JPEG and WebP are images here, and none may be over {@value #MAX_BYTES}
 * bytes.
 */
final class ImageBytes {

    static final int MAX_BYTES = 10 * 1024 * 1024;

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] RIFF = {'R', 'I', 'F', 'F'};
    private static final byte[] WEBP = {'W', 'E', 'B', 'P'};
    private static final int WEBP_FORM_AT = 8;

    private static final Map<String, String> EXTENSIONS = Map.of("image/png", "png", "image/jpeg", "jpg",
            "image/webp", "webp");

    private ImageBytes() {
    }

    /** The media type of {@code bytes}, or empty when they are not a PNG, JPEG or WebP of at most 10 MiB. */
    static Optional<String> mediaTypeOf(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            return Optional.empty();
        }
        if (startsWith(bytes, 0, PNG)) {
            return Optional.of("image/png");
        }
        if (startsWith(bytes, 0, JPEG)) {
            return Optional.of("image/jpeg");
        }
        if (startsWith(bytes, 0, RIFF) && startsWith(bytes, WEBP_FORM_AT, WEBP)) {
            return Optional.of("image/webp");
        }
        return Optional.empty();
    }

    /** The file extension of one of the three media types {@link #mediaTypeOf} answers. */
    static String extensionOf(String mediaType) {
        return EXTENSIONS.get(mediaType);
    }

    private static boolean startsWith(byte[] bytes, int offset, byte[] prefix) {
        if (bytes.length < offset + prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[offset + i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
