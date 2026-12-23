package com.flowcortex.billing.vietqr;

/** The member already has an open order for another package and did not ask to replace it. */
class OpenOrderExistsException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient VietqrOrder open;

    OpenOrderExistsException(VietqrOrder open) {
        super("another top-up order is open");
        this.open = open;
    }

    VietqrOrder open() {
        return open;
    }
}
