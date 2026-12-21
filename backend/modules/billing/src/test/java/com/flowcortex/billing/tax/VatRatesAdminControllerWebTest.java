package com.flowcortex.billing.tax;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.shared.web.LocaleConfig;
import com.flowcortex.shared.web.LocalizedMessage;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.LocaleResolver;

class VatRatesAdminControllerWebTest {

    private static final AnnotationConfigApplicationContext LOCALE =
            new AnnotationConfigApplicationContext(LocaleConfig.class);
    private static final UUID ACTOR = UUID.fromString("7d1b5a0e-3c1f-4f55-9a43-0a2f5d9b6c11");
    private static final UUID PUBLISHED = UUID.fromString("0a2f5d9b-6c11-4f55-9a43-7d1b5a0e3c1f");

    @AfterAll
    static void close() {
        LOCALE.close();
    }

    private final VatRates rates = mock(VatRates.class);
    private final VatRatePublisher publisher = mock(VatRatePublisher.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new VatRatesAdminController(rates, publisher))
            .setControllerAdvice(new VatRatesProblemHandler(LOCALE, LOCALE.getBean(LocaleResolver.class)))
            .build();

    private static MockHttpServletRequestBuilder set(String body) {
        return post("/api/v1/admin/vat-rates").principal(ACTOR::toString)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void aWholeRateIsPublishedAndTheNewRowIdAnswered() throws Exception {
        VatRateEntry row = new VatRateEntry(PUBLISHED, 800, LocalDate.of(2026, 11, 24), null, null);
        when(publisher.publish(any(), eq(ACTOR))).thenReturn(new PublishedVatRate(PUBLISHED, List.of(row)));

        mvc.perform(set("{\"rateBps\":800,\"sourceNote\":\"decree\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishedRateId").value(PUBLISHED.toString()))
                .andExpect(jsonPath("$.rates[0].rateBps").value(800));

        verify(publisher).publish(new PublishVatRate("VN", "it_services", 800, "decree"), ACTOR);
    }

    @Test
    void aFractionalRateIsRefusedNotRoundedDown() throws Exception {
        mvc.perform(set("{\"rateBps\":850.5}")).andExpect(status().isBadRequest());

        verifyNoInteractions(publisher);
    }

    @Test
    void aRateAboveAHundredPercentIsRefused() throws Exception {
        mvc.perform(set("{\"rateBps\":10001}")).andExpect(status().isBadRequest());

        verifyNoInteractions(publisher);
    }

    @Test
    void aMissingRateIsRefused() throws Exception {
        mvc.perform(set("{}")).andExpect(status().isBadRequest());

        verifyNoInteractions(publisher);
    }

    @Test
    void anUnknownCategoryIsRefused() throws Exception {
        mvc.perform(set("{\"rateBps\":800,\"category\":\"finance\"}")).andExpect(status().isBadRequest());

        verifyNoInteractions(publisher);
    }

    @Test
    void timelineExplicitJurisdictionAndConflictHandlerWork() throws Exception {
        VatRateEntry row = new VatRateEntry(PUBLISHED, 800, LocalDate.of(2026, 11, 24), null, "decree");
        when(rates.timeline("VN", "it_services")).thenReturn(List.of(row));
        when(publisher.publish(any(), eq(ACTOR))).thenReturn(new PublishedVatRate(PUBLISHED, List.of(row)));

        mvc.perform(get("/api/v1/admin/vat-rates"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jurisdiction").value("VN"))
                .andExpect(jsonPath("$.rates[0].rateBps").value(800));

        mvc.perform(set("{\"jurisdiction\":\"VN\",\"category\":\"it_services\",\"rateBps\":800}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishedRateId").value(PUBLISHED.toString()));

        when(publisher.publish(any(), eq(ACTOR)))
                .thenThrow(new VatRateConflictException(VatRateConflictException.IN_USE,
                        new LocalizedMessage("vatRate.inUse")));
        mvc.perform(set("{\"rateBps\":1000}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("vat_rate_in_use"));
    }
}
