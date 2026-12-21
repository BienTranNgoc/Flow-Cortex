package com.flowcortex.app.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StreamUtils;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The shipped {@code flux-schnell} rows of {@code V2026.12.22.300}: a disabled, tier-less catalog row for the
 * self-hosted provider and a 0-credit per-image price. The Postgres container is shared across IT classes, so the
 * test puts the shipped rows back by running the migration's own SQL (every statement is
 * {@code ON CONFLICT DO NOTHING}) and removes them again afterwards.
 */
@Testcontainers
@SpringBootTest
class SelfhostImageSeedIT extends AbstractPostgresBootTest {

    private static final String MIGRATION = "db/migration/V2026.12.22.300__image_gen_selfhost_flux.sql";

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void removeShippedRows() {
        jdbc.update("DELETE FROM rate_card WHERE rate_card_ref = 'image.gen' AND model_key = 'flux-schnell'");
        jdbc.update("DELETE FROM model_catalog WHERE capability = 'image.gen' AND model_key = 'flux-schnell'");
    }

    private void applyMigration() throws IOException {
        jdbc.execute(StreamUtils.copyToString(new ClassPathResource(MIGRATION).getInputStream(),
                StandardCharsets.UTF_8));
    }

    @Test
    void theCatalogRowIsShippedDisabledWithoutATier() throws IOException {
        applyMigration();

        Map<String, Object> row = jdbc.queryForMap("SELECT provider_key, vendor_label, maker_label, mode, enabled, tier "
                + "FROM model_catalog WHERE capability = 'image.gen' AND model_key = 'flux-schnell'");
        assertThat(row).containsEntry("provider_key", "selfhost-image").containsEntry("vendor_label", "Self-hosted")
                .containsEntry("maker_label", "Black Forest Labs").containsEntry("mode", "image")
                .containsEntry("enabled", false).containsEntry("tier", null);
    }

    @Test
    void thePriceIsZeroCreditsPerImageFromTheRateCardEpoch() throws IOException {
        applyMigration();

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT pricing_unit, provider_key, credits_per_unit, "
                + "markup_pct, effective_from, effective_to FROM rate_card "
                + "WHERE rate_card_ref = 'image.gen' AND model_key = 'flux-schnell'");
        assertThat(rows).hasSize(1);
        Map<String, Object> price = rows.get(0);
        assertThat(price).containsEntry("pricing_unit", "per_image").containsEntry("provider_key", "selfhost-image")
                .containsEntry("effective_to", null);
        assertThat((BigDecimal) price.get("credits_per_unit")).isEqualByComparingTo("0");
        assertThat((BigDecimal) price.get("markup_pct")).isEqualByComparingTo("0");
    }

    @Test
    void runningItAgainKeepsAnAdminEdit() throws IOException {
        applyMigration();
        jdbc.update("UPDATE model_catalog SET enabled = true, tier = 'standard' "
                + "WHERE capability = 'image.gen' AND model_key = 'flux-schnell'");
        jdbc.update("UPDATE rate_card SET credits_per_unit = 25 "
                + "WHERE rate_card_ref = 'image.gen' AND model_key = 'flux-schnell'");

        applyMigration();

        Map<String, Object> row = jdbc.queryForMap("SELECT enabled, tier FROM model_catalog "
                + "WHERE capability = 'image.gen' AND model_key = 'flux-schnell'");
        assertThat(row).containsEntry("enabled", true).containsEntry("tier", "standard");
        assertThat(jdbc.queryForObject("SELECT credits_per_unit FROM rate_card "
                + "WHERE rate_card_ref = 'image.gen' AND model_key = 'flux-schnell'", BigDecimal.class))
                .isEqualByComparingTo("25");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rate_card "
                + "WHERE rate_card_ref = 'image.gen' AND model_key = 'flux-schnell'", Integer.class)).isEqualTo(1);
    }
}
