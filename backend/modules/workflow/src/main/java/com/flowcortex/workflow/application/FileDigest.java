package com.flowcortex.workflow.application;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** What a file holds: its SHA-256 in lowercase hex and its size. */
record FileDigest(String sha256, long bytes) {

    private static final int BUFFER = 64 * 1024;

    /** Reads {@code file} to its end without holding it in memory; the caller closes it. */
    static FileDigest of(InputStream file) throws IOException {
        MessageDigest sha256;
        try {
            sha256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
        byte[] buffer = new byte[BUFFER];
        long bytes = 0;
        for (int read = file.read(buffer); read >= 0; read = file.read(buffer)) {
            sha256.update(buffer, 0, read);
            bytes += read;
        }
        return new FileDigest(HexFormat.of().formatHex(sha256.digest()), bytes);
    }
}
