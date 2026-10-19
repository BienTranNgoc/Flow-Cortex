package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Product Video render step maps the speech step's word-timing file as an optional input.
 * Flyway already applied the migration at boot; re-runs execute the same classpath SQL inside the
 * test transaction, which rolls every change back.
 */
@Testcontainers
@SpringBootTest
@Transactional
class ProductVideoSpeechWordsMigrationIT extends AbstractPostgresBootTest {

    private static final String MIGRATION = "db/migration/V2026.10.19.001__product_video_speech_words.sql";
    private static final String RENDER_CONFIG =
            "SELECT config::text FROM workflow_step WHERE workflow_id = '9aa35334-b672-4b6c-93e8-1a4c2cc14301'"
                    + " AND step_order = 7";
    private static final String ROLLBACK = """
            UPDATE workflow_step SET config = jsonb_set(config, '{outputInputs}', COALESCE((SELECT jsonb_agg(e)
              FROM jsonb_array_elements(config->'outputInputs') e WHERE e->>'inputKey' <> 'speech_words'),
              '[]'::jsonb))
            WHERE workflow_id = '9aa35334-b672-4b6c-93e8-1a4c2cc14301' AND step_order = 7
            """;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode WORDS_MAPPING = JSON.readTree(
            "{\"stepOrder\":4,\"outputName\":\"words.json\",\"inputKey\":\"speech_words\",\"optional\":true}");

    @Autowired
    private JdbcTemplate jdbc;

    private String migration;

    @BeforeEach
    void readMigration() throws IOException {
        try (InputStream in = new ClassPathResource(MIGRATION).getInputStream()) {
            migration = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void renderStepMapsTheOptionalWordTimingsOnceAfterFlyway() {
        assertThat(inputKeys()).containsExactly("speech", "generated_video_1", "generated_video_2", "speech_words");
        assertThat(wordsMappings()).containsExactly(WORDS_MAPPING);
    }

    @Test
    void rerunningTheMigrationAddsNothing() {
        String before = renderConfig();

        assertThat(jdbc.update(migration)).isZero();

        assertThat(renderConfig()).isEqualTo(before);
        assertThat(wordsMappings()).containsExactly(WORDS_MAPPING);
    }

    @Test
    void rollbackStatementRemovesOnlyTheTimingMappingAndTheMigrationRestoresIt() {
        assertThat(jdbc.update(ROLLBACK)).isEqualTo(1);
        assertThat(inputKeys()).containsExactly("speech", "generated_video_1", "generated_video_2");

        assertThat(jdbc.update(migration)).isEqualTo(1);

        assertThat(inputKeys()).containsExactly("speech", "generated_video_1", "generated_video_2", "speech_words");
        assertThat(wordsMappings()).containsExactly(WORDS_MAPPING);
    }

    private String renderConfig() {
        return jdbc.queryForObject(RENDER_CONFIG, String.class);
    }

    private List<JsonNode> outputInputs() {
        List<JsonNode> mappings = new ArrayList<>();
        JSON.readTree(renderConfig()).get("outputInputs").forEach(mappings::add);
        return mappings;
    }

    private List<String> inputKeys() {
        return outputInputs().stream().map(mapping -> mapping.get("inputKey").asString()).toList();
    }

    private List<JsonNode> wordsMappings() {
        return outputInputs().stream()
                .filter(mapping -> "speech_words".equals(mapping.get("inputKey").asString()))
                .toList();
    }
}
