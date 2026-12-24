package com.flowcortex.billing.history;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.billing.history.AgreementReader.Agreement;
import com.flowcortex.billing.history.AgreementReader.AgreementRow;
import com.flowcortex.billing.history.AgreementReader.Purchase;
import com.flowcortex.billing.history.TransactionHistoryReader.Detail;
import com.flowcortex.billing.history.TransactionHistoryReader.Page;
import com.flowcortex.billing.history.TransactionHistoryReader.Row;
import com.flowcortex.billing.ledger.Timeline.TimelineEvent;
import com.flowcortex.billing.terms.AcceptedTermsReader;
import com.flowcortex.billing.terms.AcceptedTermsReader.Provenance;
import com.flowcortex.billing.terms.TermsUnavailableException;
import com.flowcortex.shared.web.GlobalExceptionHandler;
import com.flowcortex.shared.web.LocaleConfig;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.LocaleResolver;
import tools.jackson.databind.ObjectMapper;

class TransactionsAndAgreementsWebTest {

    private static final AnnotationConfigApplicationContext LOCALE =
            new AnnotationConfigApplicationContext(LocaleConfig.class);
    private static final UUID USER = UUID.randomUUID();
    private static final UUID TX = UUID.randomUUID();
    private static final UUID REV = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final String ORDER_REF = "fc_0123456789abcdef0123456789abcdef";

    @AfterAll
    static void close() {
        LOCALE.close();
    }

    private final TransactionHistoryReader txReader = mock(TransactionHistoryReader.class);
    private final AgreementReader agReader = mock(AgreementReader.class);
    private final ObjectMapper mapper = new ObjectMapper();

    private MockMvc mvc() {
        LocaleResolver locales = LOCALE.getBean(LocaleResolver.class);
        return MockMvcBuilders.standaloneSetup(
                        new TransactionsController(txReader),
                        new AgreementsController(agReader))
                .setControllerAdvice(
                        new GlobalExceptionHandler(LOCALE, locales),
                        new TransactionsProblemHandler(LOCALE, locales),
                        new AgreementsProblemHandler(LOCALE, locales))
                .build();
    }

    @Test
    void transactionsRoutesAndProblemHandlerWork() throws Exception {
        Row row = new Row(TX, "plan_purchase", "Pro", 199_000L, "succeeded", NOW, NOW, null, false, null, false,
                "professional", null);
        Detail detail = new Detail(TX, "plan_purchase", "Pro", 199_000L, "succeeded", NOW, NOW, ORDER_REF, "momo",
                "qr", "qr", "123", "paid", 500L, "added", List.of(new TimelineEvent(NOW, "paid", null)), false, null,
                false, "professional", null);
        when(txReader.page(eq(USER), any())).thenReturn(new Page(List.of(row), 1));
        when(txReader.findOwn(USER, TX)).thenReturn(Optional.of(detail), Optional.empty());
        when(txReader.findOwnByOrder(USER, ORDER_REF)).thenReturn(Optional.of(detail), Optional.empty());
        MockMvc mvc = mvc();

        mvc.perform(get("/api/v1/billing/transactions").principal(USER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(TX.toString()))
                .andExpect(jsonPath("$.meta.total").value(1))
                .andExpect(jsonPath("$.data[0].planId").value("professional"));

        mvc.perform(get("/api/v1/billing/transactions").param("page", "-1").principal(USER::toString))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_pagination"));

        mvc.perform(get("/api/v1/billing/transactions/" + TX).principal(USER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderRef").value(ORDER_REF))
                .andExpect(jsonPath("$.credits").value(500))
                .andExpect(jsonPath("$.creditStatus").value("added"))
                .andExpect(jsonPath("$.timeline[0].kind").value("paid"));

        mvc.perform(get("/api/v1/billing/transactions/" + TX).principal(USER::toString))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("transaction_not_found"));

        mvc.perform(get("/api/v1/billing/transactions/bad-uuid").principal(USER::toString))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("transaction_not_found"));

        mvc.perform(get("/api/v1/billing/transactions/by-order/" + ORDER_REF).principal(USER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TX.toString()));

        mvc.perform(get("/api/v1/billing/transactions/by-order/" + ORDER_REF).principal(USER::toString))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/billing/transactions/by-order/bad_ref").principal(USER::toString))
                .andExpect(status().isNotFound());
    }

    @Test
    void agreementsRoutesAndProblemHandlerWork() throws Exception {
        Purchase purchase = new Purchase(TX, NOW, NOW, 199_000L, "VND", "plan_purchase", "succeeded", "Pro");
        Provenance prov = new Provenance("pinned", AcceptedTermsReader.SLUG, REV, NOW);
        AgreementRow agRow = new AgreementRow(purchase, prov);
        Agreement ag = new Agreement(purchase, prov, mapper.readTree("[]"), mapper.readTree("{}"));

        when(agReader.page(eq(USER), any())).thenReturn(new AgreementReader.Page(List.of(agRow), 1));
        when(agReader.find(USER, TX)).thenReturn(Optional.of(ag), Optional.empty());
        MockMvc mvc = mvc();

        mvc.perform(get("/api/v1/billing/agreements").principal(USER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].purchase.transactionId").value(TX.toString()))
                .andExpect(jsonPath("$.data[0].terms.revisionId").value(REV.toString()));

        mvc.perform(get("/api/v1/billing/agreements/" + TX).principal(USER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purchase.amountVnd").value(199_000));

        mvc.perform(get("/api/v1/billing/agreements/" + TX).principal(USER::toString))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("payment_agreement_not_found"));

        mvc.perform(get("/api/v1/billing/agreements/not-uuid").principal(USER::toString))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("payment_agreement_not_found"));

        when(agReader.find(USER, TX)).thenThrow(new TermsUnavailableException());
        mvc.perform(get("/api/v1/billing/agreements/" + TX).principal(USER::toString))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("payment_agreement_terms_unavailable"));
    }
}
