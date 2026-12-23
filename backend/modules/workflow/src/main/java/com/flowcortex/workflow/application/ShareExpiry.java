package com.flowcortex.workflow.application;

/**
 * What a visibility request says about the expiry of the share link: nothing ({@link #KEEP}), no expiry
 * ({@link #NONE}), or an ISO-8601 instant still to be parsed.
 */
public record ShareExpiry(boolean mentioned, String text) {

    public static final ShareExpiry KEEP = new ShareExpiry(false, null);
    public static final ShareExpiry NONE = new ShareExpiry(true, null);

    public static ShareExpiry at(String text) {
        return new ShareExpiry(true, text);
    }
}
