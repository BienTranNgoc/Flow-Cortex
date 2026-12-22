package com.flowcortex.community.application;

/** Which posts the feed lists and in what order. */
public enum FeedSort {
    NEWEST,
    /** Newest first, only from members the reader follows. */
    FOLLOWING,
    /** Most liked first among the posts of the last 30 days. */
    POPULAR,
    /** What the reader saved, last saved first. */
    SAVED
}
