package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * The Vietnamese dub workflow seed, re-run against the steps an earlier version of the seed left behind:
 * Flyway already applied it at boot, so the test puts the older rows back and executes the same classpath
 * SQL inside the test transaction, which rolls every change back for the other tests of the shared database.
 */
@Testcontainers
@SpringBootTest
@Transactional
class DubWorkflowSeedIT extends AbstractPostgresBootTest {

    private static final String MIGRATION = "db/migration/V2026.12.23.952__vietnamese_dub_workflow_seed.sql";
    private static final UUID WORKFLOW = UUID.fromString("6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Step CHECK_VIDEO =
            step(1, "check_video", "probe", "{\"maxDurationMs\":60049,\"requireAudio\":true}", null);
    private static final Step EXTRACT_AUDIO = step(2, "extract_audio", "extract_audio", "{}", null);
    private static final Step TRANSCRIBE = step(3, "transcribe_chinese", "transcribe", """
            {"language":"zh","outputInputs":[
              {"stepOrder":2,"outputName":"source-audio.wav","inputKey":"audio"}]}""", null);
    private static final Step TRANSLATE = step(4, "translate_to_vietnamese", "translate", "{}", null);
    private static final Step REVIEW = step(5, "review_lines", "APPROVAL_CHECKPOINT", "{}", null);
    private static final Step VOICE = step(7, "voice_lines", "tts", "{}", "{step:5.segments}");

    private static final List<Step> OLDER_STEPS = List.of(CHECK_VIDEO, EXTRACT_AUDIO, TRANSCRIBE, TRANSLATE, REVIEW,
            step(6, "separate_music", "separate_audio", "{}", null),
            VOICE,
            step(8, "compose_dub", "compose_dub", """
                    {"label":"Lồng tiếng AI","outputInputs":[
                      {"stepOrder":6,"outputName":"accompaniment.wav","inputKey":"music"},
                      {"stepOrder":7,"outputName":"voice.wav","inputKey":"voice","optional":true},
                      {"stepOrder":7,"outputName":"voice-manifest.json","inputKey":"manifest"}]}""", null));

    private static final List<Step> SEEDED_STEPS = List.of(CHECK_VIDEO, EXTRACT_AUDIO, TRANSCRIBE, TRANSLATE, REVIEW,
            step(6, "separate_music", "separate_audio", "{\"stems\":\"no_vocals\"}", null),
            VOICE,
            step(8, "compose_dub", "compose_sales_dub", """
                    {"label":"Lồng tiếng AI","outputInputs":[
                      {"stepOrder":6,"outputName":"no_vocals.m4a","inputKey":"music"},
                      {"stepOrder":7,"outputName":"voice.wav","inputKey":"voice","optional":true},
                      {"stepOrder":7,"outputName":"voice-manifest.json","inputKey":"manifest"}]}""", null));

    @Autowired
    private JdbcTemplate jdbc;

    private String seed;

    @BeforeEach
    void putTheOlderRowsBack() throws IOException {
        try (InputStream in = new ClassPathResource(MIGRATION).getInputStream()) {
            seed = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(jdbc.update("UPDATE workflow SET is_shared = true, visibility = 'private', status = 'published'"
                + " WHERE id = ?", WORKFLOW)).isEqualTo(1);
        for (Step step : OLDER_STEPS) {
            assertThat(jdbc.update("UPDATE workflow_step SET step_order = ?, name = ?, type = ?, config = ?::jsonb,"
                    + " input_ref = ? WHERE id = ?", step.order(), step.name(), step.type(), step.config().toString(),
                    step.inputRef(), step.id())).isEqualTo(1);
        }
        assertThat(steps()).isEqualTo(OLDER_STEPS);
    }

    @Test
    void theOlderStepsBecomeTheSeededOnesAndTheWorkflowIsPublic() {
        Map<String, Object> before = workflow();

        jdbc.execute(seed);

        assertThat(steps()).isEqualTo(SEEDED_STEPS);
        assertThat(workflow()).containsEntry("name", "Lồng tiếng Việt").containsEntry("is_shared", true)
                .containsEntry("visibility", "public").containsEntry("status", "published")
                .containsEntry("owner_id", before.get("owner_id"))
                .containsEntry("created_at", before.get("created_at"));
    }

    @Test
    void runningItAgainChangesNothing() {
        jdbc.execute(seed);
        Map<String, Object> workflowAfterFirstRun = workflow();

        jdbc.execute(seed);

        assertThat(steps()).isEqualTo(SEEDED_STEPS);
        assertThat(workflow()).isEqualTo(workflowAfterFirstRun);
    }

    /** Every step of the workflow, so an extra or a missing one fails the comparison too. */
    private List<Step> steps() {
        return jdbc.query("SELECT id, step_order, name, type, config::text AS config, input_ref FROM workflow_step"
                + " WHERE workflow_id = ? ORDER BY step_order", (row, index) -> new Step(
                        row.getObject("id", UUID.class), row.getInt("step_order"), row.getString("name"),
                        row.getString("type"), JSON.readTree(row.getString("config")), row.getString("input_ref")),
                WORKFLOW);
    }

    /** The workflow row without {@code updated_at}, the one column every run of the seed moves. */
    private Map<String, Object> workflow() {
        return jdbc.queryForMap("SELECT owner_id, name, is_shared, visibility, status, created_at FROM workflow"
                + " WHERE id = ?", WORKFLOW);
    }

    private static Step step(int order, String name, String type, String config, String inputRef) {
        return new Step(UUID.fromString("6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f201" + order), order, name, type,
                JSON.readTree(config), inputRef);
    }

    private record Step(UUID id, int order, String name, String type, JsonNode config, String inputRef) {}
}
