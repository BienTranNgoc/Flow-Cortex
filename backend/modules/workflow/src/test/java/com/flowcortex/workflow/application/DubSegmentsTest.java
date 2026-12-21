package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.workflow.application.DubSegments.Segment;
import java.text.Normalizer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class DubSegmentsTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void readsSegmentsFromArrayAndWrapperObjectAndNormalizesVietnamese() {
        String decomposedVi = Normalizer.normalize("ti\u1ebfng Vi\u1ec7t", Normalizer.Form.NFD);
        String wrapped = "{\"segments\":[{\"index\":0,\"startMs\":100,\"endMs\":2100,\"zh\":\"\u4f60\u597d\","
                + "\"vi\":\"" + decomposedVi + "\",\"edited\":true},"
                + "{\"index\":1,\"startMs\":2200,\"endMs\":3200,\"zh\":123}]}";

        List<Segment> segments = DubSegments.read(json, wrapped);
        assertThat(segments).hasSize(2);
        assertThat(segments.get(0).index()).isEqualTo(0);
        assertThat(segments.get(0).slotMs()).isEqualTo(2000L);
        assertThat(segments.get(0).zh()).isEqualTo("\u4f60\u597d");
        assertThat(segments.get(0).vi()).isEqualTo(Normalizer.normalize(decomposedVi, Normalizer.Form.NFC));
        assertThat(segments.get(0).edited()).isTrue();
        assertThat(segments.get(1).zh()).isNull();
        assertThat(segments.get(1).vi()).isNull();
        assertThat(segments.get(1).edited()).isFalse();

        List<Segment> bare = DubSegments.read(json, "[{\"index\":0,\"startMs\":0,\"endMs\":500}]");
        assertThat(bare).hasSize(1);
        assertThat(DubSegments.limit(12.5, bare.getFirst())).isEqualTo(6);
        assertThat(DubSegments.length(decomposedVi)).isEqualTo(10);
    }

    @Test
    void rejectsMalformedOrInvalidSegments() {
        assertThatThrownBy(() -> DubSegments.read(json, null))
                .isInstanceOf(StepFailedException.class)
                .satisfies(ex -> assertThat(((StepFailedException) ex).code()).isEqualTo("contract_violation"));
        assertThatThrownBy(() -> DubSegments.read(json, "{broken"))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> DubSegments.read(json, "{\"segments\":\"not-array\"}"))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> DubSegments.read(json, "{}"))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> DubSegments.read(json, "[{\"index\":\"a\",\"startMs\":0,\"endMs\":100}]"))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> DubSegments.read(json, "[{\"index\":0,\"startMs\":\"a\",\"endMs\":100}]"))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> DubSegments.read(json, "[{\"index\":0,\"startMs\":0,\"endMs\":\"a\"}]"))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> DubSegments.read(json, "[{\"index\":0,\"startMs\":100,\"endMs\":100}]"))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> DubSegments.read(json,
                "[{\"index\":0,\"startMs\":0,\"endMs\":100},{\"index\":0,\"startMs\":100,\"endMs\":200}]"))
                .isInstanceOf(StepFailedException.class);
    }

    @Test
    void parsesProviderLinesAndHandlesInvalidAnswers() {
        assertThat(DubSegments.lines(json, (String) null)).isNull();
        assertThat(DubSegments.lines(json, "{broken")).isNull();
        assertThat(DubSegments.lines(json, "{}")).isNull();
        assertThat(DubSegments.lines(json, "[{\"index\":\"bad\",\"vi\":\"ok\"}]")).isNull();
        assertThat(DubSegments.lines(json, "[{\"index\":0,\"vi\":123}]")).isNull();
        assertThat(DubSegments.lines(json, "[{\"index\":0,\"vi\":\"a\"},{\"index\":0,\"vi\":\"b\"}]")).isNull();

        Map<Integer, String> parsed = DubSegments.lines(json,
                "[{\"index\":0,\"vi\":\"xin ch\u00e0o\"},{\"index\":1,\"vi\":\"t\u1ea1m bi\u1ec7t\"}]");
        assertThat(parsed).containsExactlyInAnyOrderEntriesOf(Map.of(0, "xin ch\u00e0o", 1, "t\u1ea1m bi\u1ec7t"));
    }

    @Test
    void mapsLlmJsonResultsAndFailureFactoriesAndDubDisabledException() {
        assertThat(DubSegments.lines(json, new LlmJsonResult.Answered("[{\"index\":1,\"vi\":\"hi\"}]", "m", 1, 1)))
                .containsEntry(1, "hi");
        assertThat(DubSegments.lines(json, new LlmJsonResult.Blocked("SAFETY"))).isNull();
        assertThat(DubSegments.lines(json, new LlmJsonResult.Failed(LlmJsonResult.Kind.UNUSABLE))).isNull();

        assertThatThrownBy(() -> DubSegments.lines(json, new LlmJsonResult.Failed(LlmJsonResult.Kind.QUOTA_EXCEEDED)))
                .isInstanceOf(StepFailedException.class)
                .satisfies(ex -> assertThat(((StepFailedException) ex).code()).isEqualTo("provider_quota_exceeded"));

        assertThatThrownBy(() -> DubSegments.lines(json, new LlmJsonResult.Failed(LlmJsonResult.Kind.TIMEOUT)))
                .isInstanceOf(StepFailedException.class)
                .satisfies(ex -> assertThat(((StepFailedException) ex).code()).isEqualTo("provider_unavailable"));

        assertThat(DubSegments.dubDisabled().code()).isEqualTo("dub_disabled");

        DubDisabledException disabled = new DubDisabledException();
        assertThat(disabled.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(disabled.getBody().getProperties()).containsEntry("code", DubDisabledException.CODE);
    }
}
