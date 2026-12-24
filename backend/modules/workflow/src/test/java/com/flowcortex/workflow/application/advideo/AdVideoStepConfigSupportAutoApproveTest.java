package com.flowcortex.workflow.application.advideo;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.api.AdVideoDraft;
import com.flowcortex.workflow.application.HumanSteps;
import org.junit.jupiter.api.Test;

/** How the draft's {@code autoApprove} flag reaches the checkpoint steps' config. */
class AdVideoStepConfigSupportAutoApproveTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static AdVideoDraft draft(boolean autoApprove) {
        return new AdVideoDraft("Mug", "A mug", null, null, null, "9:16", "showroom-v1", null, null, null, null,
                null, autoApprove);
    }

    @Test
    void anAutoApproveDraftMarksACheckpointWithNoConfigAutoApprove() throws Exception {
        String config = AdVideoStepConfigSupport.enrichStepConfig(HumanSteps.APPROVAL_CHECKPOINT, null,
                draft(true));

        assertThat(JSON.readTree(config).get("autoApprove").booleanValue()).isTrue();
    }

    @Test
    void anAutoApproveDraftKeepsTheCheckpointsOwnConfigKeys() throws Exception {
        String config = AdVideoStepConfigSupport.enrichStepConfig(HumanSteps.APPROVAL_CHECKPOINT,
                "{\"kind\":\"script_review\"}", draft(true));

        JsonNode node = JSON.readTree(config);
        assertThat(node.get("kind").asText()).isEqualTo("script_review");
        assertThat(node.get("autoApprove").booleanValue()).isTrue();
    }

    @Test
    void anAutoApproveDraftNeverApprovesTheKeyframeReview() {
        assertThat(AdVideoStepConfigSupport.enrichStepConfig(HumanSteps.APPROVAL_CHECKPOINT,
                "{\"kind\":\"keyframe_review\"}", draft(true))).isEqualTo("{\"kind\":\"keyframe_review\"}");
    }

    @Test
    void aBlankConfigIsTreatedLikeNoConfig() throws Exception {
        String config = AdVideoStepConfigSupport.enrichStepConfig(HumanSteps.APPROVAL_CHECKPOINT, "  ",
                draft(true));

        assertThat(JSON.readTree(config).get("autoApprove").booleanValue()).isTrue();
    }

    @Test
    void aDraftWithoutAutoApproveLeavesTheCheckpointConfigUntouched() {
        assertThat(AdVideoStepConfigSupport.enrichStepConfig(HumanSteps.APPROVAL_CHECKPOINT,
                "{\"kind\":\"keyframe_review\"}", draft(false))).isEqualTo("{\"kind\":\"keyframe_review\"}");
        assertThat(AdVideoStepConfigSupport.enrichStepConfig(HumanSteps.APPROVAL_CHECKPOINT, null, draft(false)))
                .isNull();
    }

    @Test
    void autoApproveIsNeverInjectedIntoANonCheckpointStep() {
        assertThat(AdVideoStepConfigSupport.enrichStepConfig("generate_script", null, draft(true))).isNull();
        assertThat(AdVideoStepConfigSupport.enrichStepConfig("generate_video", "{\"a\":1}", draft(true)))
                .isEqualTo("{\"a\":1}");
    }
}
