package com.flowcortex.billing.settings;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.settings.api.SettingChangeEntry;
import com.flowcortex.settings.api.SettingDescription;
import com.flowcortex.settings.api.SettingScope;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.SettingType;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.web.GlobalExceptionHandler;
import com.flowcortex.shared.web.LocaleConfig;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.LocaleResolver;

class PaymentSettingsAdminControllerWebTest {

    private static final AnnotationConfigApplicationContext LOCALE =
            new AnnotationConfigApplicationContext(LocaleConfig.class);
    private static final UUID ACTOR = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    @AfterAll
    static void close() {
        LOCALE.close();
    }

    private final Settings settings = mock(Settings.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final PaymentSettingMeta safeMeta = new PaymentSettingMeta("payment.safe", PaymentSettingGroup.REGION, false);
    private final PaymentSettingMeta dangerMeta = new PaymentSettingMeta("payment.danger", PaymentSettingGroup.REFUND, true);

    private MockMvc mvc() {
        when(settings.declaredKeys(SettingScope.PAYMENT_OPS)).thenReturn(Set.of("payment.safe", "payment.danger"));
        PaymentSettingCatalog catalog = new PaymentSettingCatalog(List.of(safeMeta, dangerMeta), settings);
        LocaleResolver locales = LOCALE.getBean(LocaleResolver.class);
        return MockMvcBuilders.standaloneSetup(new PaymentSettingsAdminController(settings, catalog, users))
                .setControllerAdvice(new GlobalExceptionHandler(LOCALE, locales))
                .build();
    }

    private static SettingDescription desc(String name) {
        return new SettingDescription(name, SettingType.SWITCH, List.of(), null, null, true, true,
                SettingSource.STORED, true, null, true);
    }

    @Test
    void listAndHistoryCoverActorsNullActorsAndUnknownKeys() throws Exception {
        MockMvc mvc = mvc();
        when(settings.describe(SettingScope.PAYMENT_OPS)).thenReturn(List.of(desc("payment.danger"), desc("payment.safe")));

        mvc.perform(get("/api/v1/admin/payment-settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].key").value("payment.safe"))
                .andExpect(jsonPath("$[0].group").value("region"))
                .andExpect(jsonPath("$[1].key").value("payment.danger"))
                .andExpect(jsonPath("$[1].dangerous").value(true));

        SettingChangeEntry withActor = new SettingChangeEntry(UUID.randomUUID(), "payment.safe", "false", "true",
                ACTOR, "toggle", NOW);
        SettingChangeEntry noActor = new SettingChangeEntry(UUID.randomUUID(), "payment.safe", null, "false",
                null, null, NOW);
        when(settings.history(SettingScope.PAYMENT_OPS, Optional.of("payment.safe"), 0, 25))
                .thenReturn(new PageView<>(List.of(withActor, noActor), 0, 25, 2));
        when(users.findEmailsByIds(Set.of(ACTOR))).thenReturn(Map.of(ACTOR, "admin@example.com"));

        mvc.perform(get("/api/v1/admin/payment-settings/history").param("key", "payment.safe"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].actorEmail").value("admin@example.com"))
                .andExpect(jsonPath("$.items[1].actorEmail").isEmpty());

        when(settings.history(SettingScope.PAYMENT_OPS, Optional.empty(), 0, 25))
                .thenReturn(new PageView<>(List.of(noActor), 0, 25, 1));

        mvc.perform(get("/api/v1/admin/payment-settings/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].actorId").isEmpty());
        verify(users, never()).findEmailsByIds(Set.of());

        mvc.perform(get("/api/v1/admin/payment-settings/history").param("key", "unknown.key"))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateCoversUnknownReasonRequiredAndProceed() throws Exception {
        MockMvc mvc = mvc();
        when(settings.write(eq("payment.safe"), eq(SettingScope.PAYMENT_OPS), any(), eq(ACTOR), eq(null)))
                .thenReturn(desc("payment.safe"));
        when(settings.write(eq("payment.danger"), eq(SettingScope.PAYMENT_OPS), any(), eq(ACTOR), eq("emergency")))
                .thenReturn(desc("payment.danger"));

        mvc.perform(put("/api/v1/admin/payment-settings/unknown.key").principal(ACTOR::toString)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":true}"))
                .andExpect(status().isNotFound());

        mvc.perform(put("/api/v1/admin/payment-settings/payment.danger").principal(ACTOR::toString)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":false}"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("paymentSetting.reasonRequired"));

        mvc.perform(put("/api/v1/admin/payment-settings/payment.danger").principal(ACTOR::toString)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":false,\"reason\":\"emergency\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("payment.danger"));

        mvc.perform(put("/api/v1/admin/payment-settings/payment.safe").principal(ACTOR::toString)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("payment.safe"));
    }
}
