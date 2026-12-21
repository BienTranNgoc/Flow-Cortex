package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.shared.web.GlobalExceptionHandler;
import com.flowcortex.shared.web.LocaleConfig;
import com.flowcortex.workflow.api.ClipDailyLimitException;
import com.flowcortex.workflow.api.ClipRegionBlockedException;
import java.time.Instant;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.LocaleResolver;

class ClipGuardProblemHandlerWebTest {

    private static final AnnotationConfigApplicationContext LOCALE =
            new AnnotationConfigApplicationContext(LocaleConfig.class);
    private static final Pattern LEAKS = Pattern.compile("H3|MiniMax|licen[cs]e|\\d+\\.\\d+\\.\\d+\\.\\d+",
            Pattern.CASE_INSENSITIVE);

    @AfterAll
    static void close() {
        LOCALE.close();
    }

    @RestController
    static class Refusing {
        @GetMapping("/region")
        String region() {
            throw new ClipRegionBlockedException();
        }

        @GetMapping("/limit")
        String limit() {
            throw new ClipDailyLimitException(5, Instant.parse("2026-12-18T17:00:00Z"));
        }
    }

    private MockMvc mvc() {
        LocaleResolver locales = LOCALE.getBean(LocaleResolver.class);
        return MockMvcBuilders.standaloneSetup(new Refusing())
                .setControllerAdvice(new ClipGuardProblemHandler(LOCALE, locales),
                        new GlobalExceptionHandler(LOCALE, locales))
                .build();
    }

    @Test
    void aBlockedRegionAnswers403WithItsCodeAndAPlainMessage() throws Exception {
        MvcResult result = mvc().perform(get("/region"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CLIP_REGION_BLOCKED"))
                .andExpect(jsonPath("$.type").value("https://flow-cortex.dev/problems/clip-region-blocked"))
                .andReturn();

        assertThat(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .doesNotContainPattern(LEAKS);
    }

    @Test
    void theDailyLimitAnswers429WithTheLimitAndWhenItReopens() throws Exception {
        MvcResult result = mvc().perform(get("/limit"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("CLIP_DAILY_LIMIT"))
                .andExpect(jsonPath("$.type").value("https://flow-cortex.dev/problems/clip-daily-limit"))
                .andExpect(jsonPath("$.limit").value(5))
                .andExpect(jsonPath("$.reopensAt").value("2026-12-18T17:00:00Z"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("5")))
                .andReturn();

        assertThat(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .doesNotContainPattern(LEAKS);
    }
}
