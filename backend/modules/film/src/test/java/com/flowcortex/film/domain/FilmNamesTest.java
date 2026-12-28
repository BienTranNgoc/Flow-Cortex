package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FilmNamesTest {

    @Test
    void theTitleComesFirstThenItsEndingsUpToNine() {
        assertThat(FilmNames.candidates("Đèn")).startsWith("Đèn", "Đèn (2)", "Đèn (3)").endsWith("Đèn (9)")
                .hasSize(9);
    }

    @Test
    void aTitleOfTheFullLengthIsCutSoThatItsEndingFits() {
        String longest = "đ".repeat(FilmNames.MAX);

        assertThat(FilmNames.candidates(longest).get(1))
                .isEqualTo("đ".repeat(FilmNames.MAX - 4) + " (2)")
                .hasSize(FilmNames.MAX);
    }
}
