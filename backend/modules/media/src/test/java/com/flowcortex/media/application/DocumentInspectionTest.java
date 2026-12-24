package com.flowcortex.media.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.media.application.DocumentInspection.Verdict;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocumentInspectionTest {

    private static final byte[] OLE2 = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1};

    @TempDir
    private Path temp;

    private Verdict inspect(String extension, byte[] content) throws IOException {
        Verdict verdict = DocumentInspection.inspect(extension, content, temp);
        try (var left = Files.list(temp)) {
            assertThat(left).isEmpty();
        }
        return verdict;
    }

    private static byte[] zip(String... names) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (String name : names) {
                out.putNextEntry(new ZipEntry(name));
                out.write("<xml/>".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static byte[] docx() throws IOException {
        return zip("[Content_Types].xml", "word/document.xml");
    }

    private static byte[] pptx() throws IOException {
        return zip("[Content_Types].xml", "ppt/presentation.xml");
    }

    @Test
    void acceptsRealDocxPptxAndPdfStructures() throws IOException {
        assertThat(inspect("docx", docx())).isEqualTo(Verdict.OK);
        assertThat(inspect("pptx", pptx())).isEqualTo(Verdict.OK);
        assertThat(inspect("pdf", "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII))).isEqualTo(Verdict.OK);
    }

    @Test
    void refusesAPlainZipAndOneOfficeTypePosingAsTheOther() throws IOException {
        assertThat(inspect("docx", zip("notes.txt"))).isEqualTo(Verdict.WRONG_TYPE);
        assertThat(inspect("docx", zip("word/document.xml"))).isEqualTo(Verdict.WRONG_TYPE);
        assertThat(inspect("pptx", docx())).isEqualTo(Verdict.WRONG_TYPE);
        assertThat(inspect("docx", pptx())).isEqualTo(Verdict.WRONG_TYPE);
    }

    @Test
    void refusesADamagedArchiveAndTextNamedPdf() throws IOException {
        byte[] whole = docx();

        assertThat(inspect("docx", Arrays.copyOf(whole, whole.length / 2))).isEqualTo(Verdict.WRONG_TYPE);
        assertThat(inspect("pdf", "hello".getBytes(StandardCharsets.US_ASCII))).isEqualTo(Verdict.WRONG_TYPE);
        assertThat(inspect("pdf", docx())).isEqualTo(Verdict.WRONG_TYPE);
        assertThat(inspect("docx", new byte[0])).isEqualTo(Verdict.WRONG_TYPE);
    }

    @Test
    void tellsAnOle2FileNamedAsAnOfficeDocumentApart() throws IOException {
        assertThat(inspect("docx", OLE2)).isEqualTo(Verdict.PROTECTED_OR_OLD);
        assertThat(inspect("pptx", OLE2)).isEqualTo(Verdict.PROTECTED_OR_OLD);
        assertThat(inspect("pdf", OLE2)).isEqualTo(Verdict.WRONG_TYPE);
    }

    /** The central directory claims a near 2 GB entry; reading only the directory never inflates it. */
    @Test
    void anEntryDeclaringAHugeSizeCostsNothing() throws IOException {
        byte[] archive = docx();
        for (int i = 0; i < archive.length - 4; i++) {
            if (archive[i] == 'P' && archive[i + 1] == 'K' && archive[i + 2] == 1 && archive[i + 3] == 2) {
                // Uncompressed size sits 24 bytes into a central directory header.
                Arrays.fill(archive, i + 24, i + 27, (byte) 0xFF);
                archive[i + 27] = 0x7F;
            }
        }

        assertThat(inspect("docx", archive)).isEqualTo(Verdict.OK);
    }
}
