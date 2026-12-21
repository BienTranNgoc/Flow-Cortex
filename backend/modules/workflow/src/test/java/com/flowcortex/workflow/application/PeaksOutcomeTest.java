package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class PeaksOutcomeTest {

    @Test
    void createsAllOutcomeVariantsAndRetryLaterExceptions() {
        float[] vals = new float[] {0.1f, 0.9f};
        PeaksOutcome.Peaks peaks = new PeaksOutcome.Peaks(vals);
        PeaksOutcome.NotDecodable notDecodable = new PeaksOutcome.NotDecodable();
        PeaksOutcome.StoreUnavailable storeUnavailable = new PeaksOutcome.StoreUnavailable();

        assertThat(peaks.values()).containsExactly(0.1f, 0.9f);
        assertThat(notDecodable).isInstanceOf(PeaksOutcome.class);
        assertThat(storeUnavailable).isInstanceOf(PeaksOutcome.class);

        PeaksRetryLaterException busy = PeaksRetryLaterException.busy();
        assertThat(busy.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(busy.getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                .isEqualTo(Integer.toString(PeaksRetryLaterException.RETRY_AFTER_SECONDS));

        PeaksRetryLaterException unavailable = PeaksRetryLaterException.unavailable();
        assertThat(unavailable.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(unavailable.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("10");
    }
}
