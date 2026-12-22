package com.flowcortex.llm.api.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.llm.api.image.ImageOutcome.Generated;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class ImageOutcomeTest {

    private static final GeneratedImage IMAGE = new GeneratedImage(new byte[] {1}, "image/png");

    @Test
    void aGenerationHoldsOneToFourImages() {
        assertThat(new Generated(List.of(IMAGE)).images()).hasSize(1);
        assertThat(new Generated(Collections.nCopies(4, IMAGE)).images()).hasSize(4);
        assertThatThrownBy(() -> new Generated(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Generated(Collections.nCopies(5, IMAGE)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
