package com.flowcortex.llm.vendor;

import java.util.Objects;

/**
 * Why a vendor call did not deliver. {@code vendorStatus} is the HTTP status (or the vendor's job state),
 * {@code vendorCode} the vendor's machine-readable error code; both are empty when there is none.
 * {@code detail} is redacted: it never holds a key, a header or a URL query string.
 */
public record VendorFailure(Reason reason, String vendorStatus, String vendorCode, String detail) {

    /** The closed set a vendor answer maps to. */
    public enum Reason {
        NOT_CONFIGURED,
        CONTENT_REFUSED,
        NO_RESULT,
        RATE_LIMITED,
        VENDOR_UNAVAILABLE,
        VENDOR_REJECTED,
        TIMEOUT
    }

    public VendorFailure {
        Objects.requireNonNull(reason, "reason");
        vendorStatus = vendorStatus == null ? "" : vendorStatus;
        vendorCode = vendorCode == null ? "" : vendorCode;
        detail = detail == null ? "" : detail;
    }

    public static VendorFailure of(Reason reason, String detail) {
        return new VendorFailure(reason, "", "", detail);
    }
}
