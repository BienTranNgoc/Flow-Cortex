package com.flowcortex.workflow.web;

/** Query bounds shared by every run list, so the member and admin lists refuse the same inputs. */
final class RunListBounds {

    static final int MAX_PAGE_SIZE = 100;
    /** Keeps {@code page * size} within an {@code int}, the offset type Spring Data pages with. */
    static final int MAX_PAGE = Integer.MAX_VALUE / MAX_PAGE_SIZE;
    static final String RUN_STATUS_PATTERN = "running|waiting_approval|completed|error|cancelling|cancelled";

    private RunListBounds() {
    }
}
