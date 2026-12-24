package com.flowcortex.workflow.web.advideo;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.workflow.api.ClipAvailability;
import com.flowcortex.workflow.api.ClipAvailabilityReader;
import com.flowcortex.workflow.api.RunStepCredits;
import com.flowcortex.workflow.application.advideo.AdVideoPresetCatalog;
import com.flowcortex.workflow.application.advideo.AdVideoService;
import com.flowcortex.workflow.web.CurrentUserResolver;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** The template catalogue tells the form, before submit, whether the caller may start a clip run. */
class AdVideosControllerClipAvailabilityWebTest {

    private final ClipAvailabilityReader clips = mock(ClipAvailabilityReader.class);
    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final AdVideoPresetCatalog catalog = mock(AdVideoPresetCatalog.class);
    private final UUID owner = UUID.randomUUID();

    private static HandlerMethodArgumentResolver jwtOrNone(boolean signedIn) {
        return new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return Jwt.class.equals(parameter.getParameterType());
            }

            @Override
            public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
                    NativeWebRequest request, WebDataBinderFactory binder) {
                return signedIn
                        ? Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString()).build()
                        : null;
            }
        };
    }

    private MockMvc mvc(boolean signedIn) {
        return mvc(signedIn, false);
    }

    private MockMvc mvc(boolean signedIn, boolean mcUploadEnabled) {
        when(users.require(any())).thenReturn(owner);
        when(catalog.templates(any())).thenReturn(List.of());
        when(catalog.mcPresets()).thenReturn(List.of());
        when(catalog.backgroundPresets()).thenReturn(List.of());
        return MockMvcBuilders
                .standaloneSetup(new AdVideosController(mock(AdVideoService.class), catalog, users,
                        mock(CreditAccounts.class), clips, mock(RunStepCredits.class), mcUploadEnabled))
                .setCustomArgumentResolvers(jwtOrNone(signedIn))
                .build();
    }

    @Test
    void theTemplatesResponseSaysWhetherAnMcPhotoCanBeUploaded() throws Exception {
        when(clips.forOwner(owner)).thenReturn(ClipAvailability.open());

        mvc(true, false).perform(get("/api/v1/ad-videos/templates"))
                .andExpect(jsonPath("$.mcUploadEnabled").value(false));
        mvc(true, true).perform(get("/api/v1/ad-videos/templates"))
                .andExpect(jsonPath("$.mcUploadEnabled").value(true));
    }

    @Test
    void anOpenGuardReportsAvailable() throws Exception {
        when(clips.forOwner(owner)).thenReturn(ClipAvailability.open());

        mvc(true).perform(get("/api/v1/ad-videos/templates"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clipAvailability.available").value(true))
                .andExpect(jsonPath("$.clipAvailability.reason").doesNotExist());
    }

    @Test
    void theColdStartNoticeIsReportedAsABoolean() throws Exception {
        when(clips.forOwner(owner)).thenReturn(ClipAvailability.open().withColdStartNotice(true));
        mvc(true).perform(get("/api/v1/ad-videos/templates"))
                .andExpect(jsonPath("$.clipAvailability.coldStartNotice").value(true));

        when(clips.forOwner(owner)).thenReturn(ClipAvailability.open());
        mvc(true).perform(get("/api/v1/ad-videos/templates"))
                .andExpect(jsonPath("$.clipAvailability.coldStartNotice").value(false));
    }

    @Test
    void aBlockedRegionReportsTheReasonWithoutNumbers() throws Exception {
        when(clips.forOwner(owner)).thenReturn(ClipAvailability.regionBlocked());

        mvc(true).perform(get("/api/v1/ad-videos/templates"))
                .andExpect(jsonPath("$.clipAvailability.available").value(false))
                .andExpect(jsonPath("$.clipAvailability.reason").value("REGION"))
                .andExpect(jsonPath("$.clipAvailability.limit").doesNotExist());
    }

    @Test
    void theDailyLimitReportsTheLimitAndWhenItReopens() throws Exception {
        when(clips.forOwner(owner)).thenReturn(
                ClipAvailability.dailyLimit(5, Instant.parse("2026-12-18T17:00:00Z")));

        mvc(true).perform(get("/api/v1/ad-videos/templates"))
                .andExpect(jsonPath("$.clipAvailability.available").value(false))
                .andExpect(jsonPath("$.clipAvailability.reason").value("DAILY_LIMIT"))
                .andExpect(jsonPath("$.clipAvailability.limit").value(5))
                .andExpect(jsonPath("$.clipAvailability.reopensAt").value("2026-12-18T17:00:00Z"));
    }

    @Test
    void anAnonymousCallerIsJudgedByRegionAlone() throws Exception {
        when(clips.forOwner(null)).thenReturn(ClipAvailability.regionBlocked());

        mvc(false).perform(get("/api/v1/ad-videos/templates"))
                .andExpect(jsonPath("$.clipAvailability.reason").value("REGION"));
    }
}
