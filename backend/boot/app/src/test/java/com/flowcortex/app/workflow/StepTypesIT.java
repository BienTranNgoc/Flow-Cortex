package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.catalog.ModelCatalogService;
import com.flowcortex.llm.catalog.ModelRowRules.ModelRowDraft;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code GET /api/v1/step-types} against the real app with credits on, at the seeded prices and catalog. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class StepTypesIT extends AbstractWorkflowHttpIT {

    private static final String PATH = "/api/v1/step-types";
    private static final List<String> ENTRY_KEYS = List.of("type", "schema", "pin", "prices", "files");
    private static final List<String> FIELD_KEYS = List.of("key", "kind", "required", "choices", "min", "max",
            "maxLength", "maxItems", "default", "closed", "fields");

    @Autowired
    private ModelCatalogService catalog;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> read(String token) {
        ResponseEntity<Map[]> response = get(PATH, token, Map[].class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return new ArrayList<>(Arrays.asList((Map<String, Object>[]) response.getBody()));
    }

    private static Map<String, Object> entry(List<Map<String, Object>> entries, String type) {
        return entries.stream().filter(candidate -> type.equals(candidate.get("type"))).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }

    private static Map<String, Object> field(Map<String, Object> entry, String key) {
        return list(map(entry.get("schema")).get("fields")).stream()
                .filter(candidate -> key.equals(candidate.get("key"))).findFirst().orElseThrow();
    }

    @Test
    void listsTheThirtyNineTypesInNaturalStringOrder() {
        List<Map<String, Object>> entries = read(loginAs(newUser("step-types-order")));

        List<String> types = entries.stream().map(entry -> (String) entry.get("type")).toList();
        assertThat(types).hasSize(39).isSorted().first().isEqualTo("APPROVAL_CHECKPOINT");
    }

    @Test
    void everyTypeIsDeclaredAndAMediaTypePublishesItsChoice() {
        List<Map<String, Object>> entries = read(loginAs(newUser("step-types-schema")));

        Map<String, Object> driveRead = entry(entries, "drive.read");
        assertThat(map(driveRead.get("schema"))).containsEntry("declared", true).containsEntry("closed", true);
        Map<String, Object> maxFiles = field(driveRead, "maxFiles");
        assertThat(maxFiles).containsEntry("kind", "integer").containsEntry("default", 20);
        assertThat(((Number) maxFiles.get("min")).intValue()).isEqualTo(1);
        assertThat(((Number) maxFiles.get("max")).intValue()).isGreaterThanOrEqualTo(20);
        Map<String, Object> echo = entry(entries, "echo");
        assertThat(map(echo.get("schema"))).containsEntry("declared", true).containsEntry("closed", false)
                .containsEntry("fields", List.of());
        assertThat(entries).allSatisfy(entry -> assertThat(map(entry.get("schema"))).containsEntry("declared", true));
        Map<String, Object> stems = field(entry(entries, "separate_audio"), "stems");
        assertThat(stems).containsEntry("kind", "choice").containsEntry("default", "no_vocals");
        assertThat(stems.get("choices")).asList().containsExactly("vocals", "no_vocals", "both");
    }

    @Test
    void onlyImageGenRequiresAModelPinAndItsSchemaNamesNoModel() {
        List<Map<String, Object>> entries = read(loginAs(newUser("step-types-pin-required")));

        assertThat(map(entry(entries, "image.gen").get("pin"))).containsEntry("required", true);
        assertThat(list(map(entry(entries, "image.gen").get("schema")).get("fields")))
                .extracting(field -> field.get("key")).doesNotContain("model", "tier");
        assertThat(map(entry(entries, "llm.text").get("pin"))).containsEntry("required", false);
        assertThat(entries).filteredOn(entry -> !"image.gen".equals(entry.get("type")))
                .allSatisfy(entry -> assertThat(map(entry.get("pin"))).containsEntry("required", false));
    }

    @Test
    void llmTextPublishesItsClosedSchemaAndSeededPinOptions() {
        jdbcTemplate.update("INSERT INTO model_catalog (capability, model_key, provider_key, vendor_label, "
                + "maker_label, mode, tier) VALUES "
                + "('llm.text', 'gemini-3.5-flash-lite', 'gemini', 'Google', 'Google', 'text', 'cheap'), "
                + "('llm.text', 'gemini-3.8-flash', 'gemini', 'Google', 'Google', 'text', 'standard') "
                + "ON CONFLICT DO NOTHING");
        List<Map<String, Object>> entries = read(loginAs(newUser("step-types-llm-text")));

        Map<String, Object> llmText = entry(entries, "llm.text");
        Map<String, Object> schema = map(llmText.get("schema"));
        assertThat(schema).containsEntry("declared", true).containsEntry("closed", true);
        assertThat(list(schema.get("fields"))).extracting(field -> field.get("key"))
                .containsExactly("prompt", "systemInstruction", "outputFormat", "responseSchema",
                        "temperature", "maxOutputTokens");
        Map<String, Object> pin = map(llmText.get("pin"));
        assertThat(list(pin.get("models"))).extracting(model -> model.get("modelKey"))
                .contains("gemini-3.5-flash-lite", "gemini-3.8-flash");
        assertThat(pin.get("tiers")).asList().contains("cheap", "standard");
    }

    @Test
    void probeIsPricedByTheRateCardAtItsSeededTenCreditsWithTheChargedRowMarked() {
        List<Map<String, Object>> entries = read(loginAs(newUser("step-types-prices")));

        Map<String, Object> prices = map(entry(entries, "probe").get("prices"));
        assertThat(prices).containsEntry("estimatorKind", "rate_card");
        assertThat(((Number) prices.get("creditsPerRun")).longValue()).isEqualTo(10L);
        assertThat(list(prices.get("rows"))).isNotEmpty()
                .filteredOn(row -> Boolean.TRUE.equals(row.get("charged"))).hasSize(1);
    }

    @Test
    void anEnabledModelRowShowsInThePinOptionsAndADisabledOneDoesNot() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String shown = "step-types-shown-" + suffix;
        String hidden = "step-types-hidden-" + suffix;
        catalog.createModel("generate_video",
                new ModelRowDraft(shown, "step-types-it", null, null, "video", true, false, "standard"));
        catalog.createModel("generate_video",
                new ModelRowDraft(hidden, "step-types-it", null, null, "video", false, false, "premium"));

        Map<String, Object> pin = map(entry(read(loginAs(newUser("step-types-pin"))), "generate_video").get("pin"));

        assertThat(list(pin.get("models"))).extracting(model -> model.get("modelKey"))
                .contains(shown).doesNotContain(hidden);
        assertThat(list(pin.get("models")).stream().filter(model -> shown.equals(model.get("modelKey"))).findFirst()
                .orElseThrow()).containsEntry("providerKey", "step-types-it").containsEntry("tier", "standard")
                .containsEntry("vendorLabel", null).containsEntry("makerLabel", null);
        assertThat(pin.get("tiers")).asList().contains("standard");
    }

    @Test
    void everyKeyIsPresentOnEveryEntryWithNullsForWhatDoesNotApply() {
        List<Map<String, Object>> entries = read(loginAs(newUser("step-types-keys")));

        assertThat(entries).allSatisfy(entry -> assertThat(entry).containsOnlyKeys(ENTRY_KEYS));
        Map<String, Object> maxFiles = field(entry(entries, "drive.read"), "maxFiles");
        assertThat(maxFiles).containsOnlyKeys(FIELD_KEYS)
                .containsEntry("choices", null).containsEntry("maxLength", null).containsEntry("maxItems", null)
                .containsEntry("closed", null).containsEntry("fields", List.of());
        assertThat(map(entry(entries, "echo").get("pin"))).containsOnlyKeys("models", "tiers", "required");
    }

    @Test
    void stillPublishesItsImageSlotAndFetchVideoItsFilesAsASource() {
        List<Map<String, Object>> entries = read(loginAs(newUser("step-types-files")));

        Map<String, Object> still = map(entry(entries, "still").get("files"));
        assertThat(still).containsOnlyKeys("inputs", "outputs", "source", "remoteSourcesOnly")
                .containsEntry("source", true).containsEntry("remoteSourcesOnly", true);
        assertThat(list(still.get("inputs"))).hasSize(1);
        assertThat(list(still.get("inputs")).getFirst()).containsOnlyKeys("key", "numbered", "min", "max",
                        "required", "kinds", "runUpload")
                .containsEntry("key", "image").containsEntry("numbered", false).containsEntry("required", true)
                .containsEntry("runUpload", false);
        assertThat(list(still.get("inputs")).getFirst().get("kinds")).asList().containsExactly("image");
        assertThat(list(still.get("outputs"))).containsExactly(Map.of("name", "still.mp4", "kind", "video"));

        Map<String, Object> fetch = map(entry(entries, "fetch_video").get("files"));
        assertThat(fetch).containsEntry("inputs", List.of()).containsEntry("source", true)
                .containsEntry("remoteSourcesOnly", false);
        assertThat(list(fetch.get("outputs"))).containsExactly(Map.of("name", "audio", "kind", "audio"),
                Map.of("name", "video", "kind", "video"));

        Map<String, Object> llm = map(entry(entries, "llm.text").get("files"));
        assertThat(llm).containsEntry("inputs", null).containsEntry("outputs", null);
    }

    @Test
    void anAnonymousCallerIsRefused() {
        assertThat(get(PATH, null, String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}
