package com.flowcortex.connector.api;

/**
 * A file sent with a Telegram message: by {@code url}, which Telegram downloads itself, or as an {@code upload} of its
 * bytes. Telegram takes only PDF and ZIP documents by URL, so any other document needs the upload.
 */
public record TelegramMedia(Kind kind, String url, Upload upload) {

    /** Which Telegram send method carries the file. */
    public enum Kind { PHOTO, VIDEO, DOCUMENT }

    /** The file itself; Telegram takes a photo of up to 10 MB and any other file of up to 50 MB. */
    public record Upload(String fileName, String mime, byte[] bytes) {

        @Override
        public String toString() {
            return "Upload[bytes=" + bytes.length + "]";
        }
    }

    public TelegramMedia(Kind kind, String url) {
        this(kind, url, null);
    }

    public static TelegramMedia ofUpload(Kind kind, String fileName, String mime, byte[] bytes) {
        return new TelegramMedia(kind, null, new Upload(fileName, mime, bytes));
    }
}
