package com.flowcortex.app.llm;

import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StreamUtils;

/**
 * The shipped Ollama {@code llm.text} rows, put back by running the migrations' own SQL. The Postgres container
 * is shared across IT classes and several of them delete catalog and text rate rows, so a test that needs the
 * shipped rows re-applies the files (every statement is {@code ON CONFLICT DO NOTHING}) instead of trusting
 * what is left.
 */
public final class OllamaTextSeed {

    /** Ships disabled and without a tier. */
    public static final String MODEL_KEY = "ollama/qwen2.5:3b";

    /** The default model: ships enabled at tier {@code standard}. */
    public static final String DEFAULT_MODEL_KEY = "ollama/qwen3.5:4b";

    private static final List<String> MIGRATIONS = List.of(
            "db/migration/V2026.12.19.300__llm_text_ollama_catalog_and_rates.sql",
            "db/migration/V2026.12.23.720__ollama_default_text_model.sql");

    private OllamaTextSeed() {
    }

    /** Deletes the shipped rows, then runs the migrations' SQL, so the result is exactly what they ship. */
    public static void reseed(JdbcTemplate jdbc) {
        remove(jdbc);
        for (String migration : MIGRATIONS) {
            try {
                String sql = StreamUtils.copyToString(new ClassPathResource(migration).getInputStream(),
                        java.nio.charset.StandardCharsets.UTF_8);
                jdbc.execute(sql);
            } catch (java.io.IOException ex) {
                throw new IllegalStateException("cannot read " + migration, ex);
            }
        }
    }

    public static void remove(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM rate_card WHERE rate_card_ref = 'text' AND model_key IN (?, ?)", MODEL_KEY,
                DEFAULT_MODEL_KEY);
        jdbc.update("DELETE FROM model_catalog WHERE capability = 'llm.text' AND model_key IN (?, ?)", MODEL_KEY,
                DEFAULT_MODEL_KEY);
    }
}
