package com.flowcortex.llm.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class LlmSlotRequestTest {

    @Test
    void aBlankSlotOrBlankUserTextIsRefused() {
        assertThatIllegalArgumentException().isThrownBy(() -> new LlmSlotRequest(" ", null, "q", null, null))
                .withMessageContaining("slot");
        assertThatIllegalArgumentException().isThrownBy(() -> new LlmSlotRequest("s", null, "", null, null))
                .withMessageContaining("userText");
        assertThatIllegalArgumentException().isThrownBy(() -> new LlmSlotRequest("s", null, null, null, null));
    }

    @Test
    void aTemperatureOutsideZeroToTwoIsRefusedAndTheBoundsAreAccepted() {
        assertThatIllegalArgumentException().isThrownBy(() -> new LlmSlotRequest("s", null, "q", null, 2.5))
                .withMessageContaining("temperature");
        assertThatIllegalArgumentException().isThrownBy(() -> new LlmSlotRequest("s", null, "q", null, -0.1));
        assertThatIllegalArgumentException().isThrownBy(() -> new LlmSlotRequest("s", null, "q", null, Double.NaN));
        assertThat(new LlmSlotRequest("s", null, "q", null, 0.0).temperature()).isEqualTo(0.0);
        assertThat(new LlmSlotRequest("s", null, "q", null, 2.0).temperature()).isEqualTo(2.0);
        assertThat(new LlmSlotRequest("s", null, "q", null, null).temperature()).isNull();
    }

    @Test
    void aZeroOrNegativeDeadlineIsRefused() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new LlmSlotRequest("s", null, "q", null, null, Duration.ZERO, null))
                .withMessageContaining("deadline");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new LlmSlotRequest("s", null, "q", null, null, Duration.ofSeconds(-1), null));
        assertThat(new LlmSlotRequest("s", null, "q", null, null, Duration.ofSeconds(5), null).deadline())
                .isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void aVideoNeedsBytesASupportedMimeAndAPositiveFps() {
        byte[] bytes = {1, 2, 3};

        assertThatIllegalArgumentException().isThrownBy(() -> new LlmVideo(new byte[0], "video/mp4", 1.0))
                .withMessageContaining("bytes");
        assertThatIllegalArgumentException().isThrownBy(() -> new LlmVideo(null, "video/mp4", 1.0));
        assertThatIllegalArgumentException().isThrownBy(() -> new LlmVideo(bytes, "video/webm", 1.0))
                .withMessageContaining("video/webm");
        assertThatIllegalArgumentException().isThrownBy(() -> new LlmVideo(bytes, "video/mp4", 0))
                .withMessageContaining("fps");
        assertThatIllegalArgumentException().isThrownBy(() -> new LlmVideo(bytes, "video/mp4", Double.NaN));
        assertThat(new LlmVideo(bytes, "video/quicktime", 0.5).fps()).isEqualTo(0.5);
    }

    @Test
    void theFiveArgumentFormHasNoDeadlineAndNoVideo() {
        LlmSlotRequest request = new LlmSlotRequest("s", "sys", "q", "{}", 0.2);

        assertThat(request.deadline()).isNull();
        assertThat(request.video()).isNull();
        assertThat(request).isEqualTo(new LlmSlotRequest("s", "sys", "q", "{}", 0.2, null, null));
    }
}
