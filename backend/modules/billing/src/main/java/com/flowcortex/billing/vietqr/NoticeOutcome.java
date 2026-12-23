package com.flowcortex.billing.vietqr;

import com.fasterxml.jackson.annotation.JsonProperty;

/** What a bank notice came to, read from what was stored and what the ledger decided for it. */
public enum NoticeOutcome {
    @JsonProperty("paid") PAID,
    @JsonProperty("amount_mismatch") AMOUNT_MISMATCH,
    @JsonProperty("not_matched") NOT_MATCHED,
    @JsonProperty("already_processed") ALREADY_PROCESSED,
    @JsonProperty("already_paid") ALREADY_PAID,
    /** Stored, and not decided yet. */
    @JsonProperty("pending") PENDING
}
