package com.flowcortex.film.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.film.application.FilmAskLimitException;
import com.flowcortex.film.application.FilmCheckLimitException;
import com.flowcortex.film.application.FilmPriceChangedException;
import com.flowcortex.film.application.FilmScriptLimitException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.i18n.FixedLocaleResolver;

/** The bodies of the refusals that carry a number, as the page reads them. */
class FilmProblemHandlerTest {

    private static final String REOPENS = "2026-12-25T17:00:00Z";

    private RuntimeException thrown;

    @RestController
    class Refusing {

        @GetMapping("/refused")
        void refused() {
            throw thrown;
        }
    }

    private MockMvc mvc() {
        StaticMessageSource messages = new StaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        return MockMvcBuilders.standaloneSetup(new Refusing())
                .setControllerAdvice(new FilmProblemHandler(messages, new FixedLocaleResolver(Locale.ENGLISH)))
                .build();
    }

    private static FilmPriceChangedException priceChanged(Long credits) {
        try {
            return BeanUtils.instantiateClass(
                    FilmPriceChangedException.class.getDeclaredConstructor(Long.class), credits);
        } catch (NoSuchMethodException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void aRefusedPriceSendsThePriceOfNowAsANumberOrAsNull() throws Exception {
        thrown = priceChanged(500L);
        mvc().perform(get("/refused"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FILM_PRICE_CHANGED"))
                .andExpect(jsonPath("$.credits").value(500));

        thrown = priceChanged(null);
        mvc().perform(get("/refused"))
                .andExpect(status().isConflict())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"credits\":null")));
    }

    @Test
    void theLimitOnChecksSendsItsCodeItsNumberAndWhenItReopens() throws Exception {
        thrown = BeanUtils.instantiateClass(FilmCheckLimitException.class.getDeclaredConstructor(int.class,
                Instant.class), 100, Instant.parse(REOPENS));
        mvc().perform(get("/refused"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("FILM_CHECKS_PER_DAY"))
                .andExpect(jsonPath("$.limit").value(100))
                .andExpect(jsonPath("$.reopensAt").value(REOPENS));
    }

    @Test
    void eachLimitOnQuestionsSendsItsCodeItsNumberAndWhenItReopens() throws Exception {
        for (String limit : List.of("perMinute", "perDay")) {
            thrown = ReflectionTestUtils.invokeMethod(FilmAskLimitException.class, limit, 20, Instant.parse(REOPENS));
            mvc().perform(get("/refused"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("perDay".equals(limit) ? "FILM_ASKS_PER_DAY"
                            : "FILM_ASKS_PER_MINUTE"))
                    .andExpect(jsonPath("$.limit").value(20))
                    .andExpect(jsonPath("$.reopensAt").value(REOPENS));
        }
    }

    @Test
    void eachScriptLimitSendsItsCodeAndLimitAndOnlyTheDaySaysWhenItReopens() throws Exception {
        thrown = ReflectionTestUtils.invokeMethod(FilmScriptLimitException.class, "atOnce", 2);
        mvc().perform(get("/refused"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("FILM_SCRIPTS_AT_ONCE"))
                .andExpect(jsonPath("$.limit").value(2))
                .andExpect(jsonPath("$.reopensAt").doesNotExist());

        thrown = ReflectionTestUtils.invokeMethod(FilmScriptLimitException.class, "perDay", 20,
                Instant.parse(REOPENS));
        mvc().perform(get("/refused"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("FILM_SCRIPTS_PER_DAY"))
                .andExpect(jsonPath("$.limit").value(20))
                .andExpect(jsonPath("$.reopensAt").value(REOPENS));
    }
}
