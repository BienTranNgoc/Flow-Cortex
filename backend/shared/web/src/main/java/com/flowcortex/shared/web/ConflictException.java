package com.flowcortex.shared.web;

/**
 * Thrown by any module when a request would violate a uniqueness or state
 * constraint (e.g. a duplicate email). Mapped by {@link
 * GlobalExceptionHandler} to a 409 {@code application/problem+json} response.
 */
public class ConflictException extends RuntimeException implements LocalizedProblem {

    private final LocalizedMessage detail;
    private final String code;

    public ConflictException(LocalizedMessage detail) {
        this(detail, null);
    }

    /** {@code code} is a stable machine code a client can branch on; {@code null} when the detail alone is the contract. */
    public ConflictException(LocalizedMessage detail, String code) {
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
