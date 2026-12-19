package com.flowcortex.app.llm;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StreamUtils;

/**
 * The shipped Ollama {@code llm.text} rows, put back by running the migration's own SQL. The Postgres container
 * is shared across IT classes and several of them delete catalog and text rate rows, so a test that needs the
 * shipped rows re-applies the file (every statement is {@code ON CONFLICT DO NOTHING}) instead of trusting
 * what is left.
 */
public final class OllamaTextSeed {

    public static final String MODEL_KEY = "ollama/qwen2.5:3b";

    private static final String MIGRATION = "db/migration/V2026.12.19.300__llm_text_ollama_catalog_and_rates.sql";

    private OllamaTextSeed() {
    }

    /** Deletes the shipped rows, then runs the migration's SQL, so the result is exactly what it ships. */
    public static void reseed(JdbcTemplate jdbc) {
        remove(jdbc);
        try {
            String sql = StreamUtils.copyToString(new ClassPathResource(MIGRATION).getInputStream(),
                    java.nio.charset.StandardCharsets.UTF_8);
            jdbc.execute(sql);
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("cannot read " + MIGRATION, ex);
        }
    }

    public static void remove(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM rate_card WHERE rate_card_ref = 'text' AND model_key = ?", MODEL_KEY);
        jdbc.update("DELETE FROM model_catalog WHERE capability = 'llm.text' AND model_key = ?", MODEL_KEY);
    }
}
