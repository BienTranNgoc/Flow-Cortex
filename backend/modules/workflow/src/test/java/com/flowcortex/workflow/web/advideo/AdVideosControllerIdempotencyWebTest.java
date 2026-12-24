package com.flowcortex.workflow.web.advideo;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.shared.web.GlobalExceptionHandler;
import com.flowcortex.shared.web.LocaleConfig;
import com.flowcortex.workflow.api.AdVideoDraft;
import com.flowcortex.workflow.api.ClipAvailabilityReader;
import com.flowcortex.workflow.api.RunStepCredits;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.application.advideo.AdVideoPresetCatalog;
import com.flowcortex.workflow.application.advideo.AdVideoService;
import com.flowcortex.workflow.web.CurrentUserResolver;
import com.flowcortex.workflow.web.IdempotencyKeyRejectionHandler;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.LocaleResolver;

/**
 * The optional {@code Idempotency-Key} header of {@code POST /ad-videos/runs}: how the controller
 * hands it to the start, and what it answers for a key the header refuses.
 */
class AdVideosControllerIdempotencyWebTest {

    private static final AnnotationConfigApplicationContext LOCALE =
            new AnnotationConfigApplicationContext(LocaleConfig.class);
    private static final String URL = "/api/v1/ad-videos/runs";
    private static final String BODY = "{\"productName\":\"Mug\",\"description\":\"A mug\","
            + "\"uploadIds\":[\"" + UUID.randomUUID() + "\"],\"video\":{\"aspectRatio\":\"9:16\"}}";

    @AfterAll
    static void close() {
        LOCALE.close();
    }

    private final AdVideoService adVideos = mock(AdVideoService.class);
    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final UUID owner = UUID.randomUUID();

    /** Hands every {@code Jwt} parameter a token, standing in for the security filter chain. */
    private static final HandlerMethodArgumentResolver JWT = new HandlerMethodArgumentResolver() {
        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return Jwt.class.equals(parameter.getParameterType());
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
                NativeWebRequest request, WebDataBinderFactory binder) {
            return Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString()).build();
        }
    };

    private MockMvc mvc() {
        LocaleResolver locales = LOCALE.getBean(LocaleResolver.class);
        when(users.require(any())).thenReturn(owner);
        return MockMvcBuilders
                .standaloneSetup(new AdVideosController(adVideos, mock(AdVideoPresetCatalog.class), users, credits,
                        mock(ClipAvailabilityReader.class), mock(RunStepCredits.class), false))
                .setCustomArgumentResolvers(JWT)
                .setControllerAdvice(new IdempotencyKeyRejectionHandler(LOCALE, locales),
                        new GlobalExceptionHandler(LOCALE, locales))
                .build();
    }

    private static RunView run(UUID id, UUID owner) {
        return new RunView(id, UUID.randomUUID(), owner, "running", "{}", null, Instant.parse("2026-12-01T10:00:00Z"),
                null, List.of());
    }

    @Test
    void aValidKeyIsTrimmedAndHandedToTheStart() throws Exception {
        UUID runId = UUID.randomUUID();
        when(adVideos.start(any(), any(AdVideoDraft.class), any(), any(), any(), anyBoolean(), any()))
                .thenReturn(run(runId, owner));

        mvc().perform(post(URL).header("Idempotency-Key", "  key-1  ").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(runId.toString()));

        verify(adVideos).start(eq(owner), any(AdVideoDraft.class), any(), isNull(), isNull(), eq(false),
                eq("key-1"));
    }

    @Test
    void noHeaderStartsWithoutAKey() throws Exception {
        when(adVideos.start(any(), any(AdVideoDraft.class), any(), any(), any(), anyBoolean(), any()))
                .thenReturn(run(UUID.randomUUID(), owner));

        mvc().perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());

        verify(adVideos).start(eq(owner), any(AdVideoDraft.class), any(), isNull(), isNull(), eq(false),
                isNull());
    }

    @Test
    void aKeyOver80CharactersIsRefusedWith400AndNothingStarts() throws Exception {
        mvc().perform(post(URL).header("Idempotency-Key", "k".repeat(81)).contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors['Idempotency-Key']").exists());

        verify(adVideos, never()).start(any(), any(AdVideoDraft.class), any(), any(), any(), anyBoolean(), any());
    }

    @Test
    void aBlankKeyIsRefusedWith400() throws Exception {
        mvc().perform(post(URL).header("Idempotency-Key", "   ").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors['Idempotency-Key']").exists());

        verify(adVideos, never()).start(any(), any(AdVideoDraft.class), any(), any(), any(), anyBoolean(), any());
    }

    @Test
    void aReplayWithTheSameKeyAnswersTheSameRun() throws Exception {
        UUID runId = UUID.randomUUID();
        when(adVideos.start(any(), any(AdVideoDraft.class), any(), any(), any(), anyBoolean(), eq("replay-key")))
                .thenReturn(run(runId, owner));
        MockMvc mvc = mvc();

        for (int i = 0; i < 2; i++) {
            mvc.perform(post(URL).header("Idempotency-Key", "replay-key").contentType(MediaType.APPLICATION_JSON)
                            .content(BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(runId.toString()));
        }

        verify(adVideos, times(2)).start(eq(owner), any(AdVideoDraft.class), any(), any(), any(), eq(false),
                eq("replay-key"));
    }
}
