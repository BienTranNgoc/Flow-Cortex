package com.flowcortex.billing.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PaymentStatusChangedEventTest {

    @Test
    void anEventStoredBeforeItCarriedCreditsStillReads() {
        String stored = """
                {"transactionId": "2f1b7a3e-9d2c-4b7e-8a11-0c2d5e6f7a88",
                 "userId": "6a0d9c54-1111-4222-8333-944455556666", "kind": "topup", "itemRef": "pkg-50k",
                 "amountVnd": 50000, "fromStatus": "pending", "toStatus": "succeeded", "evidenceRef": "query:abc",
                 "changedAt": "2026-11-24T10:00:00Z"}""";

        PaymentStatusChangedEvent event =
                JsonMapper.builder().build().readValue(stored, PaymentStatusChangedEvent.class);

        assertThat(event.amountVnd()).isEqualTo(50_000);
        assertThat(event.credits()).isNull();
    }
}
