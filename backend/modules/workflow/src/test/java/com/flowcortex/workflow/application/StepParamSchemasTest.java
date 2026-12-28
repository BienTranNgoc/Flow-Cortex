package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The six declared schemas agree with the rules that check the same configs today. */
class StepParamSchemasTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SMILEY = "😀";
    private static final String UUID_TEXT = UUID.randomUUID().toString();
    private static final String CONNECTOR = "\"connector\":\"notion-main\"";
    private static final String CONNECTOR_URL = "https://api.notion.com/v1/users";
    /** Every type the engine runs or a person decides: the registered ones, the nested ones and the two human ones. */
    static final Set<String> ALL_TYPES = Set.of("echo", "fail", "generate_script", "generate_storyboard",
            "generate_speech", "generate_keyframe", "generate_video", "lipsync_video", "fetch_video", "ingest_video",
            "ingest_image", "probe", "extract_audio", "align_audio", "render_video", "separate_audio", "compose_dub",
            "inspect", "contact_sheet", "detect_shots", "still", "flip", "reframe", "derive", "grade_match",
            "concat_video", "caption_burn", "clean_overlay", "translate", "tts", "load_template", "workflow.call",
            "connector.call", "drive.read", "iterate", "image.gen", "llm.text", "evaluate_cv", "recommend_jobs",
            "fixed.text", "text.validate", "save_template", "data_store.set", "document.read", "xlsx.export",
            "docx.export", "pdf.export", "csv.export", "telegram.deliver", "email.deliver", "slack.deliver",
            "table.compute", "table.chart", "APPROVAL_CHECKPOINT", "qa.review",
            "transcribe", "compose_sales_dub");

    private static boolean ruleAccepts(String type, String config) {
        String fault = HumanSteps.QA_REVIEW.equals(type)
                ? KnownStepTypes.Validator.qaReviewFault(config)
                : StepConfigRules.fault(type, config);
        return fault == null;
    }

    private static boolean schemaAccepts(String type, String config) {
        try {
            return ParamContract.violations(StepParamSchemas.schemaOf(type),
                    config == null ? null : JSON.readTree(config)).isEmpty();
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** The rule and the schema give the same verdict on {@code config}. */
    private static void assertAlike(String type, String config, boolean accepted) {
        assertThat(ruleAccepts(type, config)).as("rule on %s %s", type, config).isEqualTo(accepted);
        assertThat(schemaAccepts(type, config)).as("schema on %s %s", type, config).isEqualTo(accepted);
    }

    private static ParamField field(String type, String key) {
        return StepParamSchemas.schemaOf(type).fields().stream().filter(f -> f.key().equals(key)).findFirst()
                .orElseThrow();
    }

    @Test
    void everyConfigTheRulesAcceptPassesTheSchema() {
        List<String[]> fixtures = List.of(
                new String[] {"workflow.call", "{\"workflowId\":\"" + UUID_TEXT + "\"}"},
                new String[] {"connector.call", "{" + CONNECTOR + ",\"url\":\"" + CONNECTOR_URL + "\"}"},
                new String[] {"connector.call", "{" + CONNECTOR + ",\"method\":\"POST\",\"url\":\"" + CONNECTOR_URL
                        + "\",\"headers\":{\"X-Trace\":\"a\"},\"body\":{\"a\":1}}"},
                new String[] {"connector.call", "{" + CONNECTOR + ",\"method\":\"PUT\",\"url\":\"" + CONNECTOR_URL
                        + "\",\"bodyFromInput\":true}"},
                new String[] {"drive.read", "{\"folderFromInput\":true}"},
                new String[] {"drive.read", "{\"folderId\":\"1AbCdEfGhIjK\"}"},
                new String[] {"drive.read", "{\"folderId\":\"1AbCdEfGhIjK\",\"folderFromInput\":false,\"maxFiles\":50}"},
                new String[] {"iterate", "{\"child\":{\"type\":\"echo\"}}"},
                new String[] {"iterate", "{\"child\":{\"type\":\"translate\",\"config\":{\"to\":\"vi\"}},"
                        + "\"maxItems\":1,\"concurrency\":10,\"onItemError\":\"fail\"}"},
                new String[] {"fetch_video", null},
                new String[] {"fetch_video", "{}"},
                new String[] {"fetch_video", "{\"url\":\"https://youtu.be/abc\",\"quality\":\"720p\",\"extractAudio\":false}"},
                new String[] {"qa.review", null},
                new String[] {"qa.review", "{}"},
                new String[] {"qa.review", "{\"instruction\":\"Ask about tone and audience\"}"},
                new String[] {"llm.text", null},
                new String[] {"llm.text", "{}"},
                new String[] {"llm.text", "{\"prompt\":\"Hello\",\"systemInstruction\":\"Be concise\","
                        + "\"outputFormat\":\"text\",\"temperature\":0.7,\"maxOutputTokens\":1024}"},
                new String[] {"llm.text", "{\"prompt\":\"Extract\",\"outputFormat\":\"json\","
                        + "\"responseSchema\":{\"type\":\"object\"},\"temperature\":0,\"maxOutputTokens\":1}"});

        for (String[] fixture : fixtures) {
            assertAlike(fixture[0], fixture[1], true);
        }
    }

    @Test
    void workflowCallIsClosedWithOneRequiredWorkflowIdOfAtMost36() {
        StepParamSchema schema = StepParamSchemas.schemaOf("workflow.call");

        assertThat(schema.declared()).isTrue();
        assertThat(schema.closed()).isTrue();
        assertThat(schema.fields()).hasSize(1);
        assertThat(field("workflow.call", "workflowId").kind()).isEqualTo(ParamField.Kind.TEXT);
        assertThat(field("workflow.call", "workflowId").required()).isTrue();
        assertThat(field("workflow.call", "workflowId").maxLength()).isEqualTo(36);
        assertAlike("workflow.call", "{}", false);
        assertAlike("workflow.call", "{\"workflowId\":5}", false);
        assertAlike("workflow.call", "{\"workflowId\":\"" + UUID_TEXT + "0\"}", false);
        assertAlike("workflow.call", "{\"workflowId\":\"" + UUID_TEXT + "\",\"x\":1}", false);
    }

    @Test
    void connectorCallDeclaresItsSixKeysWithTheRulesLimits() {
        StepParamSchema schema = StepParamSchemas.schemaOf("connector.call");

        assertThat(schema.closed()).isTrue();
        assertThat(schema.fields()).extracting(ParamField::key)
                .containsExactly("connector", "method", "url", "headers", "body", "bodyFromInput");
        assertThat(field("connector.call", "connector").required()).isTrue();
        assertThat(field("connector.call", "url").required()).isTrue();
        assertThat(field("connector.call", "url").maxLength()).isEqualTo(2048);
        assertThat(field("connector.call", "method").choices())
                .containsExactly("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD");
        assertThat(field("connector.call", "headers").kind()).isEqualTo(ParamField.Kind.MAP);
        assertThat(field("connector.call", "headers").maxItems()).isEqualTo(10);
        assertThat(field("connector.call", "body").kind()).isEqualTo(ParamField.Kind.JSON);
        assertThat(field("connector.call", "bodyFromInput").kind()).isEqualTo(ParamField.Kind.BOOLEAN);
    }

    @Test
    void connectorCallBoundsAreAcceptedOrRefusedAlike() {
        for (String method : List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")) {
            assertAlike("connector.call", "{" + CONNECTOR + ",\"method\":\"" + method + "\",\"url\":\"" + CONNECTOR_URL
                    + "\"}", true);
        }
        assertAlike("connector.call", "{" + CONNECTOR + ",\"method\":\"TRACE\",\"url\":\"" + CONNECTOR_URL + "\"}", false);
        assertAlike("connector.call", "{" + CONNECTOR + ",\"url\":\"" + url(2048) + "\"}", true);
        assertAlike("connector.call", "{" + CONNECTOR + ",\"url\":\"" + url(2049) + "\"}", false);
        assertAlike("connector.call", "{" + CONNECTOR + ",\"url\":\"" + CONNECTOR_URL + "\",\"headers\":"
                + headers(10) + "}", true);
        assertAlike("connector.call", "{" + CONNECTOR + ",\"url\":\"" + CONNECTOR_URL + "\",\"headers\":"
                + headers(11) + "}", false);
        assertAlike("connector.call", "{" + CONNECTOR + ",\"url\":\"" + CONNECTOR_URL + "\",\"bodyFromInput\":\"yes\"}", false);
        assertAlike("connector.call", "{\"url\":\"" + CONNECTOR_URL + "\"}", false);
        assertAlike("connector.call", "{" + CONNECTOR + "}", false);
        assertAlike("connector.call", "{" + CONNECTOR + ",\"url\":\"" + CONNECTOR_URL + "\",\"extra\":1}", false);
    }

    @Test
    void driveReadDeclaresNoRequiredFieldAndAcceptsBothSources() {
        StepParamSchema schema = StepParamSchemas.schemaOf("drive.read");

        assertThat(schema.closed()).isTrue();
        assertThat(schema.fields()).extracting(ParamField::key).containsExactly("folderId", "folderFromInput", "maxFiles");
        assertThat(schema.fields()).noneMatch(ParamField::required);
        assertThat(field("drive.read", "maxFiles").min()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(field("drive.read", "maxFiles").max()).isEqualByComparingTo(BigDecimal.valueOf(50));
        assertThat(field("drive.read", "maxFiles").defaultValue()).isEqualTo(20);
        assertAlike("drive.read", "{\"folderFromInput\":true}", true);
        assertAlike("drive.read", "{\"folderId\":\"1AbCdEfGhIjK\"}", true);
    }

    @Test
    void driveReadMaxFilesBoundsAreAcceptedOrRefusedAlike() {
        assertAlike("drive.read", "{\"folderFromInput\":true,\"maxFiles\":0}", false);
        assertAlike("drive.read", "{\"folderFromInput\":true,\"maxFiles\":1}", true);
        assertAlike("drive.read", "{\"folderFromInput\":true,\"maxFiles\":50}", true);
        assertAlike("drive.read", "{\"folderFromInput\":true,\"maxFiles\":51}", false);
        assertAlike("drive.read", "{\"folderFromInput\":true,\"maxFiles\":\"3\"}", false);
        assertAlike("drive.read", "{\"folderFromInput\":true,\"maxFiles\":2.5}", false);
        // The rule runs first and keeps refusing a fractional spelling; the schema only reads it as the whole number.
        assertThat(ruleAccepts("drive.read", "{\"folderFromInput\":true,\"maxFiles\":20.0}")).isFalse();
        assertThat(schemaAccepts("drive.read", "{\"folderFromInput\":true,\"maxFiles\":20.0}")).isTrue();
        assertAlike("drive.read", "{\"folderFromInput\":\"yes\"}", false);
        assertAlike("drive.read", "{\"folderFromInput\":true,\"extra\":1}", false);
    }

    @Test
    void iterateDeclaresItsKeysDefaultsAndBounds() {
        StepParamSchema schema = StepParamSchemas.schemaOf("iterate");

        assertThat(schema.closed()).isTrue();
        assertThat(schema.fields()).extracting(ParamField::key)
                .containsExactly("child", "maxItems", "concurrency", "onItemError");
        ParamField child = field("iterate", "child");
        assertThat(child.kind()).isEqualTo(ParamField.Kind.OBJECT);
        assertThat(child.required()).isTrue();
        assertThat(child.closed()).isTrue();
        assertThat(child.fields()).extracting(ParamField::key).containsExactly("type", "config");
        assertThat(child.fields().get(0).required()).isTrue();
        assertThat(child.fields().get(1).kind()).isEqualTo(ParamField.Kind.OBJECT);
        assertThat(child.fields().get(1).closed()).isFalse();
        assertThat(field("iterate", "maxItems").defaultValue()).isEqualTo(50);
        assertThat(field("iterate", "concurrency").defaultValue()).isEqualTo(3);
        assertThat(field("iterate", "onItemError").defaultValue()).isEqualTo("continue");
        assertThat(field("iterate", "onItemError").choices()).containsExactly("continue", "fail");
    }

    @Test
    void theStaticIterateChildTypeChoicesAreTheClosedChildTypeList() {
        ParamField type = field("iterate", "child").fields().get(0);

        assertThat(type.kind()).isEqualTo(ParamField.Kind.CHOICE);
        assertThat(new HashSet<>(type.choices())).isEqualTo(IterateStepConfig.CHILD_TYPES);
        assertThat(type.choices()).hasSameSizeAs(IterateStepConfig.CHILD_TYPES);
    }

    @Test
    void iterateBoundsAndChoicesAreAcceptedOrRefusedAlike() {
        String child = "{\"type\":\"echo\"}";
        for (int maxItems : new int[] {0, 1, 50, 51}) {
            assertAlike("iterate", "{\"child\":" + child + ",\"maxItems\":" + maxItems + "}", maxItems >= 1 && maxItems <= 50);
        }
        for (int concurrency : new int[] {0, 1, 10, 11}) {
            assertAlike("iterate", "{\"child\":" + child + ",\"concurrency\":" + concurrency + "}",
                    concurrency >= 1 && concurrency <= 10);
        }
        assertAlike("iterate", "{\"child\":" + child + ",\"onItemError\":\"continue\"}", true);
        assertAlike("iterate", "{\"child\":" + child + ",\"onItemError\":\"fail\"}", true);
        assertAlike("iterate", "{\"child\":" + child + ",\"onItemError\":\"skip\"}", false);
        for (String type : IterateStepConfig.CHILD_TYPES) {
            assertAlike("iterate", "{\"child\":{\"type\":\"" + type + "\"}}", true);
        }
        assertAlike("iterate", "{\"child\":{\"type\":\"\"}}", false);
        assertAlike("iterate", "{}", false);
        assertAlike("iterate", "{\"child\":{\"type\":\"echo\",\"extra\":1}}", false);
        assertAlike("iterate", "{\"child\":{\"type\":\"echo\",\"config\":[]}}", false);
        assertAlike("iterate", "{\"child\":" + child + ",\"extra\":1}", false);
    }

    @Test
    void fetchVideoDeclaresItsKeysWithTheRulesDefaultsAndChoices() {
        StepParamSchema schema = StepParamSchemas.schemaOf("fetch_video");

        assertThat(schema.closed()).isTrue();
        assertThat(schema.fields()).extracting(ParamField::key).containsExactly("url", "quality", "extractAudio");
        assertThat(schema.fields()).noneMatch(ParamField::required);
        assertThat(field("fetch_video", "quality").defaultValue()).isEqualTo("best");
        assertThat(field("fetch_video", "extractAudio").defaultValue()).isEqualTo(true);
        assertThat(new HashSet<>(field("fetch_video", "quality").choices())).isEqualTo(FetchVideoConfig.QUALITIES);
        assertThat(field("fetch_video", "quality").choices()).hasSameSizeAs(FetchVideoConfig.QUALITIES);
        assertThat(field("fetch_video", "url").maxLength()).isEqualTo(com.flowcortex.media.api.MediaJob.MAX_FETCH_URL_LENGTH);
    }

    @Test
    void fetchVideoChoicesAndBoundsAreAcceptedOrRefusedAlike() {
        for (String quality : FetchVideoConfig.QUALITIES) {
            assertAlike("fetch_video", "{\"quality\":\"" + quality + "\"}", true);
        }
        assertAlike("fetch_video", "{\"quality\":\"4k\"}", false);
        assertAlike("fetch_video", "{\"extractAudio\":true}", true);
        assertAlike("fetch_video", "{\"extractAudio\":\"yes\"}", false);
        assertAlike("fetch_video", "{\"url\":\"https://" + "a".repeat(2040) + "\"}", true);
        assertAlike("fetch_video", "{\"url\":\"https://" + "a".repeat(2041) + "\"}", false);
        assertAlike("fetch_video", "{\"url\":5}", false);
        assertAlike("fetch_video", "{\"other\":1}", false);
    }

    @Test
    void qaReviewInstructionCountsCodePointsLikeTheRule() {
        StepParamSchema schema = StepParamSchemas.schemaOf("qa.review");

        assertThat(schema.closed()).isTrue();
        assertThat(schema.fields()).extracting(ParamField::key).containsExactly("instruction");
        assertThat(field("qa.review", "instruction").maxLength()).isEqualTo(2000);
        assertAlike("qa.review", "{\"instruction\":\"" + SMILEY.repeat(2000) + "\"}", true);
        assertAlike("qa.review", "{\"instruction\":\"" + SMILEY.repeat(2001) + "\"}", false);
        assertAlike("qa.review", "{\"instruction\":\"" + "a".repeat(2000) + "\"}", true);
        assertAlike("qa.review", "{\"instruction\":\"" + "a".repeat(2001) + "\"}", false);
        assertAlike("qa.review", "{\"instruction\":7}", false);
        assertAlike("qa.review", "{\"other\":1}", false);
    }

    @Test
    void llmTextDeclaresItsSixKeysDefaultsAndBounds() {
        StepParamSchema schema = StepParamSchemas.schemaOf("llm.text");

        assertThat(schema.declared()).isTrue();
        assertThat(schema.closed()).isTrue();
        assertThat(schema.fields()).extracting(ParamField::key).containsExactly(
                "prompt", "systemInstruction", "outputFormat", "responseSchema", "temperature", "maxOutputTokens");
        assertThat(schema.fields()).noneMatch(ParamField::required);
        assertThat(field("llm.text", "prompt").maxLength()).isEqualTo(32000);
        assertThat(field("llm.text", "systemInstruction").maxLength()).isEqualTo(8000);
        assertThat(field("llm.text", "outputFormat").choices()).containsExactly("text", "json");
        assertThat(field("llm.text", "outputFormat").defaultValue()).isEqualTo("text");
        assertThat(field("llm.text", "responseSchema").kind()).isEqualTo(ParamField.Kind.JSON);
        assertThat(field("llm.text", "temperature").kind()).isEqualTo(ParamField.Kind.NUMBER);
        assertThat(field("llm.text", "temperature").min()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(field("llm.text", "temperature").max()).isEqualByComparingTo(BigDecimal.valueOf(2));
        assertThat(field("llm.text", "temperature").defaultValue()).isEqualTo(0.7);
        assertThat(field("llm.text", "maxOutputTokens").kind()).isEqualTo(ParamField.Kind.INTEGER);
        assertThat(field("llm.text", "maxOutputTokens").min()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(field("llm.text", "maxOutputTokens").max()).isEqualByComparingTo(BigDecimal.valueOf(8192));
        assertThat(field("llm.text", "maxOutputTokens").defaultValue()).isEqualTo(1024);
    }

    @Test
    void llmTextBoundsAndCrossFieldRulesAreChecked() {
        assertAlike("llm.text", "{\"prompt\":\"" + SMILEY.repeat(32000) + "\"}", true);
        assertAlike("llm.text", "{\"prompt\":\"" + SMILEY.repeat(32001) + "\"}", false);
        assertAlike("llm.text", "{\"systemInstruction\":\"" + SMILEY.repeat(8000) + "\"}", true);
        assertAlike("llm.text", "{\"systemInstruction\":\"" + SMILEY.repeat(8001) + "\"}", false);
        assertAlike("llm.text", "{\"outputFormat\":\"text\"}", true);
        assertAlike("llm.text", "{\"outputFormat\":\"json\"}", true);
        assertAlike("llm.text", "{\"outputFormat\":\"yaml\"}", false);
        assertAlike("llm.text", "{\"temperature\":0}", true);
        assertAlike("llm.text", "{\"temperature\":2}", true);
        assertAlike("llm.text", "{\"temperature\":-0.1}", false);
        assertAlike("llm.text", "{\"temperature\":2.1}", false);
        assertAlike("llm.text", "{\"maxOutputTokens\":1}", true);
        assertAlike("llm.text", "{\"maxOutputTokens\":8192}", true);
        assertAlike("llm.text", "{\"maxOutputTokens\":0}", false);
        assertAlike("llm.text", "{\"maxOutputTokens\":8193}", false);
        assertAlike("llm.text", "{\"maxOutputTokens\":10.5}", false);
        assertAlike("llm.text", "{\"model\":\"gemini-2.5-flash\",\"tier\":\"fast\"}", true);
        assertAlike("llm.text", "{\"extra\":1}", false);

        assertThat(ruleAccepts("llm.text", "{\"outputFormat\":\"text\",\"responseSchema\":{\"type\":\"object\"}}"))
                .isFalse();
        assertThat(ruleAccepts("llm.text", "{\"outputFormat\":\"json\",\"responseSchema\":[]}")).isFalse();
        assertThat(ruleAccepts("llm.text", "{\"outputFormat\":\"json\",\"responseSchema\":null}")).isFalse();
        assertThat(ruleAccepts("llm.text", "{\"outputFormat\":\"json\",\"responseSchema\":{\"type\":\"object\"}}"))
                .isTrue();
    }

    @Test
    void anUnknownOrNullTypeReadsUndeclared() {
        assertThat(StepParamSchemas.schemaOf("nope")).isSameAs(StepParamSchema.undeclared());
        assertThat(StepParamSchemas.schemaOf(null)).isSameAs(StepParamSchema.undeclared());
    }

    @Test
    void everyOneOfThe39TypesIsDeclaredExactlyOnce() {
        Set<String> holdable = new HashSet<>(new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC())
                .knownTypes());
        holdable.addAll(HumanSteps.TYPES);
        // ALL_TYPES is what GET /step-types publishes; a system-only type is declared but not published.
        Set<String> declared = new HashSet<>(ALL_TYPES);
        declared.addAll(StepTypesView.SYSTEM_ONLY);

        assertThat(ALL_TYPES).hasSize(57).doesNotContainAnyElementsOf(StepTypesView.SYSTEM_ONLY);
        assertThat(declared).containsAll(holdable);
        for (String type : declared) {
            assertThat(StepParamSchemas.schemaOf(type).declared()).as(type).isTrue();
        }
        assertThat(StepParamSchemas.declaredTypes()).containsExactlyInAnyOrderElementsOf(declared);
    }

    private static String url(int length) {
        String prefix = "https://example.com/";
        return prefix + "a".repeat(length - prefix.length());
    }

    private static String headers(int count) {
        StringBuilder out = new StringBuilder("{");
        for (int i = 0; i < count; i++) {
            out.append(i == 0 ? "" : ",").append("\"X-Part-").append(i).append("\":\"v\"");
        }
        return out.append('}').toString();
    }
}
