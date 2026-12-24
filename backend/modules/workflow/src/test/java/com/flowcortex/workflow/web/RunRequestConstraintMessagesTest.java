package com.flowcortex.workflow.web;

import com.flowcortex.workflow.web.advideo.AdVideoRunRequest;

import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.EnglishBundle;
import com.flowcortex.workflow.api.RunOptions;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.Conventions;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

/**
 * The custom {@code @AssertTrue} sentences are bundle keys named after the request record and its
 * property; renaming either would silently fall back to the generic "must be true".
 */
class RunRequestConstraintMessagesTest {

    private static final LocalValidatorFactoryBean VALIDATOR = new LocalValidatorFactoryBean();

    @BeforeAll
    static void startValidator() {
        VALIDATOR.afterPropertiesSet();
    }

    @AfterAll
    static void closeValidator() {
        VALIDATOR.close();
    }

    @Test
    void aStartRunRequestKeepsTodaysCustomSentences() {
        UUID upload = UUID.randomUUID();

        assertThat(englishErrors(new StartRunRequest(null, upload, List.of(upload, upload), null, null, null)))
                .containsEntry("uploadSelectionUnambiguous", "Use uploadId or uploadIds, not both")
                .containsEntry("uploadOrderDistinct", "uploadIds must not contain duplicates");
    }

    @Test
    void anUnknownVoiceResolvesTheBundleKeyOfTheNestedPath() {
        assertThat(englishErrors(startWith(new RunOptionsRequest("robot", null))))
                .containsOnly(Map.entry("options.voice", "Voice must be female or male"));
    }

    @Test
    void salesFactsOutsideTheirLimitsAreNamedOneByOne() {
        String price = "Enter a price from 1.000 to 1.000.000.000 VND.";

        assertThat(englishErrors(startWith(sales("a".repeat(81), 999L, "b".repeat(81))))).containsOnly(
                Map.entry("options.sales.product", "Keep the product name to 80 characters."),
                Map.entry("options.sales.price", price),
                Map.entry("options.sales.offer", "Keep the offer to 80 characters."));
        assertThat(englishErrors(startWith(sales(null, 1_000_000_001L, null))))
                .containsOnly(Map.entry("options.sales.price", price));
        assertThat(englishErrors(startWith(sales("a".repeat(80), 1_000L, "b".repeat(80))))).isEmpty();
        assertThat(englishErrors(startWith(sales(null, 1_000_000_000L, null)))).isEmpty();
    }

    @Test
    void blankSalesFactsAreAPlainDubAndTypedOnesAreTrimmed() {
        assertThat(sales(" ", null, "").toOptions()).isEqualTo(new RunOptions("female", null));
        assertThat(sales(" Quạt mini ", 199_000L, " ").toOptions())
                .isEqualTo(new RunOptions("female", new RunOptions.Sales("Quạt mini", 199_000L, null)));
    }

    private static RunOptionsRequest sales(String product, Long price, String offer) {
        return new RunOptionsRequest("female", new RunOptionsRequest.SalesRequest(product, price, offer));
    }

    private static StartRunRequest startWith(RunOptionsRequest options) {
        return new StartRunRequest(null, null, null, null, options, null);
    }

    @Test
    void aAdVideoRunRequestKeepsTodaysCustomSentences() {
        UUID upload = UUID.randomUUID();
        AdVideoRunRequest request = new AdVideoRunRequest("Lamp", "A desk lamp", "Buy now", " ", null,
                List.of(upload, upload), new AdVideoRunRequest.VideoConfig("9:16"), null);

        assertThat(englishErrors(request))
                .containsEntry("distinctUploads", "uploadIds must not contain duplicates")
                .containsEntry("noBlankOptionalClaims", "price, promotion, and cta must be omitted or contain text");
    }

    @Test
    void aBlankCtaAloneBreaksTheOptionalClaimsRule() {
        AdVideoRunRequest request = new AdVideoRunRequest("Lamp", "A desk lamp", " ", "199000", null,
                List.of(UUID.randomUUID()), new AdVideoRunRequest.VideoConfig("9:16"), null);

        assertThat(englishErrors(request))
                .containsOnly(Map.entry("noBlankOptionalClaims",
                        "price, promotion, and cta must be omitted or contain text"));
    }

    @Test
    void aAdVideoRunRequestTakesOneToThreeImages() {
        AdVideoRunRequest request = new AdVideoRunRequest("Lamp", "A desk lamp", null, null, null,
                List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                new AdVideoRunRequest.VideoConfig("9:16"), null);

        assertThat(englishErrors(request))
                .containsOnly(Map.entry("uploadIds", "Ad Video takes 1 to 3 product images"));
    }

    @Test
    void aFilmRequestNamesWhatItsTemplateRefuses() {
        List<String> scenes = List.of("The lamp on a desk", " The lamp lights up ", "A hand turns it off");

        assertThat(englishErrors(filmRequest("16:9", null, scenes))).isEmpty();
        assertThat(englishErrors(filmRequest("9:16", UUID.randomUUID(), scenes.subList(0, 2))))
                .containsOnlyKeys("aspectRatioOfTemplate", "onlyFilmOptions", "sceneTexts")
                .containsEntry("aspectRatioOfTemplate",
                        "film-v1 takes aspectRatio 16:9 and the other templates take 9:16");
        assertThat(englishErrors(filmRequest("16:9", null, List.of("short", scenes.get(1), scenes.get(2)))))
                .containsOnlyKeys("sceneTexts[0]");
    }

    private static AdVideoRunRequest filmRequest(String aspectRatio, UUID mcUploadId, List<String> scenes) {
        return new AdVideoRunRequest("Lamp", "A desk lamp", null, null, null, List.of(UUID.randomUUID()),
                new AdVideoRunRequest.VideoConfig(aspectRatio), null, "film-v1", null, null, mcUploadId, null, null,
                null, null, null, scenes);
    }

    /** Binds under the object name Spring MVC gives a {@code @RequestBody} of the same type. */
    private static Map<String, String> englishErrors(Object request) {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(request, Conventions.getVariableName(request));
        VALIDATOR.validate(request, result);
        return result.getFieldErrors().stream().collect(toMap(FieldError::getField, EnglishBundle::english));
    }
}
