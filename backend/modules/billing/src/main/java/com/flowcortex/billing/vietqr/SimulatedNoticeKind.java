package com.flowcortex.billing.vietqr;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Which bank notice the test panel asks for. */
enum SimulatedNoticeKind {
    @JsonProperty("exact") EXACT,
    @JsonProperty("short") SHORT,
    @JsonProperty("over") OVER,
    @JsonProperty("wrong_content") WRONG_CONTENT,
    @JsonProperty("resend_last") RESEND_LAST
}
