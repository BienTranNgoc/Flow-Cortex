package com.flowcortex.media.application;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.ZipFile;

/**
 * Whether a document's bytes are what its extension ({@code pdf}, {@code docx} or {@code pptx}) claims. An
 * Office file is a ZIP, told apart by its parts; only the archive's central directory is read, so no entry is
 * ever inflated.
 */
final class DocumentInspection {

    enum Verdict {
        OK,
        WRONG_TYPE,
        /** An OLE2 file under an Office extension: password-protected, or the old binary format. */
        PROTECTED_OR_OLD
    }

    private static final byte[] PDF = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] OLE2 = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0};

    private DocumentInspection() {
    }

    static Verdict inspect(String extension, byte[] content) {
        return inspect(extension, content, Path.of(System.getProperty("java.io.tmpdir")));
    }

    static Verdict inspect(String extension, byte[] content, Path tempDir) {
        String mainPart = switch (extension) {
            case "pdf" -> null;
            case "docx" -> "word/document.xml";
            case "pptx" -> "ppt/presentation.xml";
            default -> throw new IllegalArgumentException("Not a document extension: " + extension);
        };
        if (mainPart == null) {
            return startsWith(content, PDF) ? Verdict.OK : Verdict.WRONG_TYPE;
        }
        if (startsWith(content, OLE2)) {
            return Verdict.PROTECTED_OR_OLD;
        }
        try {
            Path file = Files.createTempFile(tempDir, "document-", ".zip");
            try {
                Files.write(file, content);
                return hasParts(file, mainPart) ? Verdict.OK : Verdict.WRONG_TYPE;
            } finally {
                Files.delete(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The document could not be inspected", e);
        }
    }

    private static boolean hasParts(Path file, String mainPart) {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            return zip.getEntry("[Content_Types].xml") != null && zip.getEntry(mainPart) != null;
        } catch (IOException notAnArchive) {
            return false;
        }
    }

    private static boolean startsWith(byte[] content, byte[] signature) {
        return content.length >= signature.length
                && Arrays.equals(content, 0, signature.length, signature, 0, signature.length);
    }
}
