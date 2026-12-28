package com.flowcortex.media.api;

/** The object store answered that it has no such object: unlike another store failure, asking again does not help. */
public class MediaObjectMissingException extends MediaStoreUnavailableException {

    public MediaObjectMissingException(String message, Throwable cause) {
        super(message, cause);
    }
}
