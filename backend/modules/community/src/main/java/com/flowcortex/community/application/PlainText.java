package com.flowcortex.community.application;

/** What members write is stored and shown as plain text. */
final class PlainText {

    private PlainText() {
    }

    /** Line breaks stay; other control characters go, a NUL among them, which Postgres refuses to store. */
    static String of(String text) {
        return text.replaceAll("[\\p{Cntrl}&&[^\\n]]", "").strip();
    }
}
