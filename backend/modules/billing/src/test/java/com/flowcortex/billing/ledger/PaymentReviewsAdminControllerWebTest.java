package com.flowcortex.billing.ledger;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class PaymentReviewsAdminControllerWebTest {

    private static final String PATH = "/api/v1/admin/payment-reviews";

    private final PaymentReviewRepository reviews = mock(PaymentReviewRepository.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new PaymentReviewsAdminController(reviews)).build();

    @Test
    void aPageCarriesThePaymentAndTheTotal() throws Exception {
        UUID payment = UUID.randomUUID();
        when(reviews.page(1, 10)).thenReturn(List.of(new PaymentReviewRepository.Row(UUID.randomUUID(),
                "partial_refund", payment, UUID.randomUUID(), "fc_1", "Top-up", 50_000, "partially_refunded", null,
                "partially_refunded", 20_000L, "ev", Instant.parse("2026-12-23T10:00:00Z"))));
        when(reviews.count()).thenReturn(11L);

        mvc.perform(get(PATH).param("page", "1").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(11))
                .andExpect(jsonPath("$.items[0].transactionId").value(payment.toString()))
                .andExpect(jsonPath("$.items[0].reason").value("partial_refund"))
                .andExpect(jsonPath("$.items[0].statedAmountVnd").value(20_000));
    }

    @Test
    void aPageOutOfRangeIsRefusedWithoutARead() throws Exception {
        for (String query : List.of("?page=-1", "?size=0", "?size=101")) {
            mvc.perform(get(PATH + query)).andExpect(status().isBadRequest());
        }
        verifyNoMoreInteractions(reviews);
    }
}
