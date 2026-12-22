package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.llm.OllamaTextSeed;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolution.Resolved;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.llm.catalog.ModelCatalogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The Ollama row enabled and its base URL set, next to a configured Gemini: a tier pin never lands on it (the row
 * has no tier) and an unpinned step still resolves to the configured default Gemini model.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.llm.gemini.api-key=it-key",
        "flowcortex.llm.ollama.base-url=http://127.0.0.1:1/v1",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class OllamaLlmTextResolutionIT extends AbstractWorkflowHttpIT {

    private static final String DEFAULT_MODEL = "gemini-3.8-flash";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ModelCatalogService catalogService;

    @Autowired
    private ModelCatalog catalog;

    @BeforeEach
    void ollamaRowEnabledAndGeminiDefaultRunnable() {
        OllamaTextSeed.reseed(jdbc);
        jdbc.update("UPDATE model_catalog SET enabled = true, not_implemented = false WHERE capability = 'llm.text'"
                + " AND model_key IN (?, ?)", OllamaTextSeed.MODEL_KEY, DEFAULT_MODEL);
        jdbc.update("UPDATE capability_catalog SET enabled = true WHERE capability = 'llm.text'");
        catalogService.switchCapability("llm.text", true);
    }

    @AfterEach
    void shippedStateAgain() {
        jdbc.update("UPDATE model_catalog SET enabled = false WHERE capability = 'llm.text' AND model_key = ?",
                OllamaTextSeed.MODEL_KEY);
        catalogService.switchCapability("llm.text", true);
    }

    @Test
    void aStandardTierPinNeverResolvesToTheOllamaModel() {
        ModelResolution resolution = catalog.resolve(
                new ModelResolveRequest("llm.text", null, "standard", DEFAULT_MODEL, true));

        assertThat(resolution).isInstanceOf(Resolved.class);
        assertThat(((Resolved) resolution).modelKey()).isNotEqualTo(OllamaTextSeed.MODEL_KEY);
        assertThat(((Resolved) resolution).providerKey()).isEqualTo("gemini");
    }

    @Test
    void anUnpinnedStepStillResolvesToTheDefaultGeminiModel() {
        ModelResolution resolution = catalog.resolve(
                new ModelResolveRequest("llm.text", null, null, DEFAULT_MODEL, true));

        assertThat(resolution).isInstanceOf(Resolved.class);
        assertThat(((Resolved) resolution).modelKey()).isEqualTo(DEFAULT_MODEL);
    }
}
