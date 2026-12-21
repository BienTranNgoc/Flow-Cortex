package com.flowcortex.billing.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.shared.web.GlobalExceptionHandler;
import com.flowcortex.shared.web.LocaleConfig;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.LocaleResolver;

class BillingProfilesControllerWebTest {

    private static final AnnotationConfigApplicationContext LOCALE =
            new AnnotationConfigApplicationContext(LocaleConfig.class);
    private static final UUID USER = UUID.randomUUID();
    private static final UUID ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    @AfterAll
    static void close() {
        LOCALE.close();
    }

    private final BillingProfiles profiles = mock(BillingProfiles.class);

    private MockMvc mvc() {
        LocaleResolver locales = LOCALE.getBean(LocaleResolver.class);
        return MockMvcBuilders.standaloneSetup(new BillingProfilesController(profiles))
                .setControllerAdvice(new GlobalExceptionHandler(LOCALE, locales),
                        new BillingProfilesProblemHandler(LOCALE, locales))
                .build();
    }

    private static BillingProfile sample() {
        return new BillingProfile(ID, "personal", "Nguyen Van A", null, "012345678901",
                "123 Le Loi", "a@example.com", true, NOW, NOW);
    }

    @Test
    void crudRoutesAndMalformedIdsAndProblemHandler() throws Exception {
        BillingProfile p = sample();
        when(profiles.list(USER)).thenReturn(List.of(p));
        when(profiles.findDefault(USER)).thenReturn(Optional.of(p), Optional.empty());
        when(profiles.find(USER, ID)).thenReturn(Optional.of(p), Optional.empty());
        when(profiles.create(eq(USER), any())).thenReturn(p);
        when(profiles.update(eq(USER), eq(ID), any())).thenReturn(p);
        when(profiles.setDefault(USER, ID)).thenReturn(p);
        MockMvc mvc = mvc();

        mvc.perform(get("/api/v1/billing/profiles").principal(USER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(ID.toString()));

        mvc.perform(get("/api/v1/billing/profiles/default").principal(USER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.id").value(ID.toString()));
        mvc.perform(get("/api/v1/billing/profiles/default").principal(USER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile").isEmpty());

        mvc.perform(get("/api/v1/billing/profiles/" + ID).principal(USER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.legalName").value("Nguyen Van A"));
        mvc.perform(get("/api/v1/billing/profiles/" + ID).principal(USER::toString))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("billing_profile_not_found"));
        mvc.perform(get("/api/v1/billing/profiles/not-a-uuid").principal(USER::toString))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("billing_profile_not_found"));

        mvc.perform(post("/api/v1/billing/profiles").principal(USER::toString)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"personal\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ID.toString()));

        mvc.perform(patch("/api/v1/billing/profiles/" + ID).principal(USER::toString)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"address\":\"x\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ID.toString()));

        mvc.perform(patch("/api/v1/billing/profiles/" + ID + "/default").principal(USER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isDefault").value(true));

        mvc.perform(delete("/api/v1/billing/profiles/" + ID).principal(USER::toString))
                .andExpect(status().isNoContent());
        verify(profiles).delete(USER, ID);

        doThrow(new BillingProfileNotFoundException()).when(profiles).delete(USER, ID);
        mvc.perform(delete("/api/v1/billing/profiles/" + ID).principal(USER::toString))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("billing_profile_not_found"));

        BillingProfileResponse.Request req = new BillingProfileResponse.Request("personal", "Name", null,
                "012345678901", "Addr", "a@b.c", true);
        assertThat(req.legalName()).isEqualTo("Name");
    }
}
