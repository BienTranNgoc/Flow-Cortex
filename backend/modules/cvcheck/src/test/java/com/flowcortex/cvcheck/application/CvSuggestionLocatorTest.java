package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.flowcortex.cvcheck.application.CvDocumentContent.CvItem;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSection;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvSuggestionPlace;
import com.flowcortex.cvcheck.application.CvSuggestionLocator.StoredSuggestion;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class CvSuggestionLocatorTest {

    private final ObjectMapper json = new ObjectMapper();

    private static List<CvSection> items(String... texts) {
        return List.of(new CvSection("s1", "EXPERIENCE", "Experience",
                IntStream.range(0, texts.length).mapToObj(i -> new CvItem("i" + (i + 1), true, texts[i])).toList()));
    }

    private static List<String> found(String original, String... texts) {
        return CvSuggestionLocator.locate(original, items(texts)).stream()
                .map(place -> texts[Integer.parseInt(place.itemId().substring(1)) - 1]
                        .substring(place.start(), place.start() + place.length()))
                .toList();
    }

    private StoredSuggestion suggestion(String original, String improved, String cvText, String... texts) {
        ObjectNode report = json.createObjectNode().put("overallScore", 70);
        ArrayNode bullets = report.putArray("rewrittenBullets");
        bullets.addObject().put("section", "Experience").put("original", original).put("improved", improved)
                .put("reason", "clearer");
        return CvSuggestionLocator.fromReport(report, cvText, items(texts)).getFirst();
    }

    @Test
    void findsAQuoteThatOccursOnceAtItsRealOffsets() {
        assertThat(CvSuggestionLocator.locate("Built APIs", items("Led a team", "We Built APIs daily")))
                .containsExactly(new CvSuggestionPlace("i2", 3, 10));
    }

    @Test
    void ignoresWhiteSpaceAndALeadingBulletSign() {
        assertThat(found("•  Built   REST\nAPIs", "Built REST\u00a0APIs")).containsExactly("Built REST\u00a0APIs");
        assertThat(found("- Built APIs", "Built APIs")).containsExactly("Built APIs");
    }

    @Test
    void ignoresUnicodeCompositionAndReturnsOffsetsOfTheStoredText() {
        String decomposed = Normalizer.normalize("Đã viết bài cho công ty", Normalizer.Form.NFD);

        assertThat(found("viết bài", decomposed))
                .containsExactly(Normalizer.normalize("viết bài", Normalizer.Form.NFD));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Built APIs;Build APIs",
            "Built APIs;built apis",
            "Java;JavaScript developer",
            "Served 50;Served 500",
            "Served 50;Served 50,000 users",
            "Served 50.000 users;Served 50,000 users",
            "000 users;Served 50,000 users",
            "viet;việt",
            "Experience in C;Experience in C++",
            "Node;Node.js",
            "Served 50;Served 50%",
            "5% cost;-5% cost",
            "APIs;REST/APIs",
            "Built APIs;Built APIs—fast"})
    void neverMatchesDifferentWords(String original, String text) {
        assertThat(found(original, text)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '#', value = {
            "Built APIs#(Built APIs).",
            "Built APIs#“Built APIs”, daily",
            "Built APIs#We [Built APIs]; then left",
            "Built APIs#Built APIs… and more"})
    void allowsOpeningAndClosingPunctuationAroundAQuote(String original, String text) {
        assertThat(found(original, text)).containsExactly(original);
    }

    @Test
    void asksNoSpaceAroundAContactPlaceholderAtTheEdgeOfAQuote() {
        assertThat(found("[PHONE_REDACTED]", "Phone:0912345678|Hanoi")).containsExactly("0912345678");
        assertThat(found("Mail [EMAIL_REDACTED]", "Mail an@example.com|Hanoi"))
                .containsExactly("Mail an@example.com");
    }

    @Test
    void returnsNoPlaceForAQuoteOverAThousandCharacters() {
        String longest = "a".repeat(1_000);

        assertThat(found(longest, longest)).containsExactly(longest);
        assertThat(found(longest + "a", longest + "a")).isEmpty();
    }

    @Test
    void matchesEveryContactPlaceholderAgainstTheRealValue() {
        assertThat(found("Contact [EMAIL_REDACTED] or [PHONE_REDACTED], see [LINK_REDACTED].",
                "Contact an.vi@example.com or +84 912 345 678, see github.com/an-dev."))
                .containsExactly("Contact an.vi@example.com or +84 912 345 678, see github.com/an-dev.");
        assertThat(found("[EMAIL_REDACTED]", "Email: an@example.com")).containsExactly("an@example.com");
    }

    @Test
    void neverTakesAPlaceholderAsRealText() {
        assertThat(found("Mail [EMAIL_REDACTED] today", "Mail [EMAIL_REDACTED] today")).isEmpty();
        assertThat(found("Call [PHONE_REDACTED]", "Call 2019 - 2023")).isEmpty();
    }

    @Test
    void quotesRegularExpressionSignsLiterally() {
        assertThat(found("Cut cost (30%) with C++ [v2] *.*", "Cut cost (30%) with C++ [v2] *.* last year"))
                .containsExactly("Cut cost (30%) with C++ [v2] *.*");
        assertThat(found("C++ .*", "Cab anything")).isEmpty();
    }

    @Test
    void returnsNoPlaceForTextSpreadOverTwoItemsAndAtMostTenPlaces() {
        assertThat(found("Built APIs", "Built", "APIs")).isEmpty();
        assertThat(found("APIs", "APIs APIs APIs APIs APIs APIs", "APIs APIs APIs APIs APIs APIs")).hasSize(10);
        assertThat(found("   ", "anything")).isEmpty();
    }

    @Test
    void namesTheOpeningItemOnlyWhenFoundOnce() {
        assertThat(suggestion("Built APIs", "Built 3 APIs", "cv", "Built APIs").openedItemId()).isEqualTo("i1");
        assertThat(suggestion("Built APIs", "x", "cv", "Built APIs", "Built APIs").openedItemId()).isNull();
        assertThat(suggestion("Built APIs", "x", "cv", "Other").openedItemId()).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Raised sales by [X%];true",
            "Write to [EMAIL_REDACTED];true",
            "Raised sales;false"})
    void marksABlank(String improved, boolean blank) {
        assertThat(suggestion("a", improved, "a", "a").hasBlank()).isEqualTo(blank);
    }

    @Test
    void listsTheNumbersTheCvDoesNotHold() {
        StoredSuggestion suggestion = suggestion("Served users", "Served 50,000 users, cut 35% and 35% in 2 weeks",
                "Served 50.000 users since 2022", "Served users");

        assertThat(suggestion.unsupportedNumbers()).containsExactly("35", "2");
    }

    @Test
    void locatesInADocumentAtTheSizeLimitsWithinTwoSeconds() {
        String text = "a.".repeat(30);
        List<CvSection> sections = List.of(new CvSection("s1", "OTHER", "",
                IntStream.range(0, 1_000).mapToObj(i -> new CvItem("i" + i, false, text)).toList()));
        List<String> originals = new ArrayList<>(List.of("[EMAIL_REDACTED]", "[PHONE_REDACTED] x",
                "[LINK_REDACTED] y", "[PHONE_REDACTED]", "[LINK_REDACTED]", "a. a. b", "a.a", text + "z"));
        String longItem = "a".repeat(5_000);
        List<CvSection> wide = List.of(new CvSection("s2", "OTHER", "",
                IntStream.range(0, 12).mapToObj(i -> new CvItem("w" + i, false, longItem + "@")).toList()));

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            for (String original : originals) {
                CvSuggestionLocator.locate(original, sections);
                CvSuggestionLocator.locate(original, wide);
            }
        });
    }
}
