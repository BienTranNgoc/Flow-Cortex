package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.application.DeliveryText.Fitted;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

class DeliveryTextTest {

    @Test
    void aTextOutputIsReadAsItsTextAndRowsAsLines() {
        assertThat(DeliveryText.readable("{\"text\":\"Xin chào\",\"words\":2}")).isEqualTo("Xin chào");
        assertThat(DeliveryText.readable("plain")).isEqualTo("plain");
        assertThat(DeliveryText.readable("[{\"Món\":\"Phở\",\"Giá\":45000},{\"Món\":\"Bún\",\"Giá\":null}]"))
                .isEqualTo("Món | Giá\nPhở | 45000\nBún | ");
        assertThat(DeliveryText.readable(null)).isEmpty();
    }

    @Test
    void onlyAnObjectWithNothingToReadIsBare() {
        assertThat(DeliveryText.isBareObject("{\"file\":\"a.pdf\",\"bytes\":3}")).isTrue();
        assertThat(DeliveryText.isBareObject("{\"text\":\"a\"}")).isFalse();
        assertThat(DeliveryText.isBareObject("{\"rows\":[{\"a\":1}]}")).isFalse();
        assertThat(DeliveryText.isBareObject("hello")).isFalse();
        assertThat(DeliveryText.isBareObject(null)).isFalse();
    }

    @Test
    void theEscapedTextFitsAndIsCutBetweenCharacters() {
        assertThat(DeliveryText.fit("a<b>&", 14, DeliveryText::escapeHtml))
                .isEqualTo(new Fitted("a&lt;b&gt;&amp;".substring(0, 10) + "…", true));
        assertThat(DeliveryText.fit("a<b>&", 15, DeliveryText::escapeHtml))
                .isEqualTo(new Fitted("a&lt;b&gt;&amp;", false));
    }

    @Test
    void aSurrogatePairIsNeverSplit() {
        assertThat(DeliveryText.fit("ab😀😀", 5, UnaryOperator.identity())).isEqualTo(new Fitted("ab😀…", true));
        assertThat(DeliveryText.fit("ab😀😀", 6, UnaryOperator.identity())).isEqualTo(new Fitted("ab😀😀", false));
    }

    @Test
    void theLongestTextOfOneMarkupCharacterStaysWithinTheLimit() {
        Fitted fitted = DeliveryText.fit("&".repeat(5_000), 1_024, DeliveryText::escapeHtml);

        assertThat(fitted.text().length()).isLessThanOrEqualTo(1_024);
        assertThat(fitted.text()).matches("(&amp;)+…");
    }
}
