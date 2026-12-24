package com.flowcortex.workflow.application.advideo;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.api.AdVideoDraft;
import java.util.List;
import org.junit.jupiter.api.Test;

class AdVideoFilmPromptsTest {

    private static final List<String> SCENES = List.of(
            "Chai nước hoa trên bàn gỗ", "Ánh nắng chiếu qua chai", "Một bàn tay cầm chai lên");

    @Test
    void eachSceneGetsItsOwnPromptInTheWrittenOrder() {
        List<String> prompts = AdVideoFilmPrompts.of(film("Nước hoa An", "Hương gỗ ấm", SCENES));

        assertThat(prompts).hasSize(3);
        for (int i = 0; i < SCENES.size(); i++) {
            assertThat(prompts.get(i))
                    .contains("Nước hoa An", "Hương gỗ ấm", SCENES.get(i))
                    .contains("keeps its exact shape", "colour", "Add no text", "price, promotion or speech");
        }
        assertThat(prompts.get(0)).doesNotContain(SCENES.get(1));
    }

    @Test
    void aPriceAndAPromotionOfTheDraftStayOutOfThePrompts() {
        AdVideoDraft draft = AdVideoDraft.of("Lamp", "A desk lamp", "Buy now", "299.000đ", "Giảm 20%", "16:9",
                "film-v1", null, null, null, null, null, false, SCENES);

        assertThat(AdVideoFilmPrompts.of(draft))
                .allSatisfy(prompt -> assertThat(prompt).doesNotContain("299.000đ", "Giảm 20%", "Buy now"));
    }

    @Test
    void aLongDescriptionIsShortenedAndTheSceneStaysWhole() {
        String scene = "s".repeat(500);
        AdVideoDraft draft = film("n".repeat(200), "word ".repeat(799) + "last", List.of(scene, scene, scene));

        assertThat(AdVideoFilmPrompts.of(draft)).allSatisfy(prompt -> {
            assertThat(prompt.length()).isBetween(AdVideoFilmPrompts.MAX_CHARS - 10, AdVideoFilmPrompts.MAX_CHARS);
            assertThat(prompt).contains("word\nScene: " + scene + "\n").doesNotContain("last");
        });
    }

    @Test
    void aDescriptionWithoutSpacesIsCutBetweenWholeCharacters() {
        AdVideoDraft draft = film("Lamp", "\uD83D\uDCA1".repeat(2000), SCENES);

        assertThat(AdVideoFilmPrompts.of(draft)).allSatisfy(prompt -> {
            int scene = prompt.indexOf("\nScene: ");
            assertThat(Character.isLowSurrogate(prompt.charAt(scene - 1))).isTrue();
        });
    }

    @Test
    void otherTemplatesHaveNoFilmPrompts() {
        assertThat(AdVideoFilmPrompts.of(AdVideoDraft.of("Lamp", "A desk lamp", null, null, null, "9:16"))).isEmpty();
    }

    private static AdVideoDraft film(String name, String description, List<String> scenes) {
        return AdVideoDraft.of(name, description, null, null, null, "16:9", "film-v1", null, null, null, null, null,
                false, scenes);
    }
}
