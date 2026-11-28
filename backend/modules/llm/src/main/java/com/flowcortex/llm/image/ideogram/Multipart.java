package com.flowcortex.llm.image.ideogram;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** A {@code multipart/form-data} body built from the JDK alone; field names and file names are the caller's constants. */
final class Multipart {

    private static final byte[] CRLF = "\r\n".getBytes(StandardCharsets.US_ASCII);

    private final String boundary = "flowcortex-" + UUID.randomUUID();

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    String contentType() {
        return "multipart/form-data; boundary=" + boundary;
    }

    Multipart text(String name, String value) {
        open("Content-Disposition: form-data; name=\"" + name + "\"");
        out.writeBytes(CRLF);
        out.writeBytes(value.getBytes(StandardCharsets.UTF_8));
        out.writeBytes(CRLF);
        return this;
    }

    Multipart file(String name, String fileName, String mediaType, byte[] bytes) {
        open("Content-Disposition: form-data; name=\"" + name + "\"; filename=\"" + fileName + "\"");
        out.writeBytes(("Content-Type: " + mediaType).getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(CRLF);
        out.writeBytes(CRLF);
        out.writeBytes(bytes);
        out.writeBytes(CRLF);
        return this;
    }

    byte[] build() {
        ByteArrayOutputStream done = new ByteArrayOutputStream();
        done.writeBytes(out.toByteArray());
        done.writeBytes(("--" + boundary + "--").getBytes(StandardCharsets.US_ASCII));
        done.writeBytes(CRLF);
        return done.toByteArray();
    }

    private void open(String disposition) {
        out.writeBytes(("--" + boundary).getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(CRLF);
        out.writeBytes(disposition.getBytes(StandardCharsets.UTF_8));
        out.writeBytes(CRLF);
    }
}
