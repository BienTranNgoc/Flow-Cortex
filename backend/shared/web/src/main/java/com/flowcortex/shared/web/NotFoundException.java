package com.flowcortex.shared.web;

/**
 * Thrown by any module when a requested resource does not exist, or exists
 * outside the caller's own scope (a cross-scope read is a 404, not a 403, so
 * scope boundaries are not discoverable). Mapped by {@link
 * GlobalExceptionHandler} to a 404 {@code application/problem+json} response.
 */
public class NotFoundException extends RuntimeException implements LocalizedProblem {

    private final LocalizedMessage detail;
    private final String code;

    public NotFoundException(LocalizedMessage detail) {
        this(detail, null);
    }

    /** {@code code} is a stable machine code a client can branch on; {@code null} when the detail alone is the contract. */
    public NotFoundException(LocalizedMessage detail, String code) {
        super(detail.toString());
        this.detail = detail;
        this.code = code;
    }

    /** The machine code, or {@code null}. */
    public String getCode() {
        return code;
    }

    /** The bundle key for the problem detail. */
    public LocalizedMessage getDetail() {
        return detail;
    }

    @Override
    public LocalizedMessage localizedDetail() {
        return detail;
    }
}
