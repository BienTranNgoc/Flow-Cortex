package com.flowcortex.billing.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.billing.ledger.OpenPayment.OrderTerms;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OpenPaymentTermsTest {

    private static final Instant EXPIRY = Instant.parse("2026-12-23T10:15:00Z");

    @Test
    void anOpeningStatedWithoutTermsCarriesNone() {
        assertThat(new OpenPayment(UUID.randomUUID(), "topup", "pkg-50k", "Top-up", 50_000L, "momo", "M1",
                Optional.empty()).terms()).isEmpty();
    }

    @Test
    void termsThatCannotBeStoredCannotBeBuilt() {
        assertRefused("credits", 0, "FCABCDEFGHJK", EXPIRY);
        assertRefused("transferCode", 1, "FCABC", EXPIRY);
        assertRefused("transferCode", 1, "fcabcdefghjk", EXPIRY);
        assertRefused("transferCode", 1, "A".repeat(20), EXPIRY);
        assertRefused("transferCode", 1, null, EXPIRY);
        assertRefused("expiresAt", 1, "FCABCDEFGHJK", null);
    }

    private static void assertRefused(String field, long credits, String code, Instant expiresAt) {
        assertThatThrownBy(() -> new OrderTerms(credits, code, expiresAt))
                .isInstanceOfSatisfying(PaymentOpeningRefusedException.class,
                        refused -> assertThat(refused.field()).isEqualTo(field));
    }
}
