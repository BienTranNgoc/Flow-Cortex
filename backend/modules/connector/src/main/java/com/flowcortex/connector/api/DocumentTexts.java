package com.flowcortex.connector.api;

/** Reads the text of a document held in memory, with the bounds a Google Drive file is read with. */
public interface DocumentTexts {

    /**
     * The text of {@code bytes} read as {@code mimeType} (PDF, DOCX or plain text): at most 50,000 characters, 200 PDF
     * pages and 20 MB of expanded DOCX text. A file that cannot be read is a {@link DriveFileText#warning()}, never an
     * exception.
     */
    DriveFileText fromBytes(byte[] bytes, String mimeType);
}
