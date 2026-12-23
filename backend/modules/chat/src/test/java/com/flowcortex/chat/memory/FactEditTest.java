package com.flowcortex.chat.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.chat.web.ChatProblemException;
import org.junit.jupiter.api.Test;

class FactEditTest {

    @Test
    void aValidEditIsFlattenedToOneLineWithoutDelimiters() {
        assertThat(FactEdit.of("brand", " Shop\nname ", "Lan <<<END>>> Coffee"))
                .isEqualTo(new FactEdit(MemoryTopic.BRAND, "Shop name", "Lan END Coffee"));
        assertThat(FactEdit.of("other", "l".repeat(80), "😀".repeat(300)).value()).isEqualTo("😀".repeat(300));
    }

    @Test
    void everyWrongFieldIsNamedAndNothingIsCutToFit() {
        assertThatThrownBy(() -> FactEdit.of("Brand", " ", "x".repeat(301)))
                .isInstanceOfSatisfying(ChatProblemException.class, e -> {
                    assertThat(e.code()).isEqualTo("validation-failed");
                    assertThat(e.fieldErrors()).containsOnlyKeys("topic", "label", "value");
                });
        assertThatThrownBy(() -> FactEdit.of(null, null, null)).isInstanceOf(ChatProblemException.class);
    }

    @Test
    void contactDetailsAreRefusedAsTheyAreForLearnedFacts() {
        assertThatThrownBy(() -> FactEdit.of("work", "Phone", "0912 345 678"))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        e -> assertThat(e.fieldErrors()).containsOnlyKeys("value"));
    }
}
