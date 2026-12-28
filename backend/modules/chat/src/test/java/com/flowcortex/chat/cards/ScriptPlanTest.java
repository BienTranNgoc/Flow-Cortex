package com.flowcortex.chat.cards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.chat.web.ChatProblemException;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ScriptPlanTest {

    private static final UUID PHOTO = UUID.randomUUID();

    private static ScriptCard card(String title, String audio, ScriptCard.Scene... scenes) {
        return new ScriptCard(ScriptCard.TYPE, "pending", 1, 0, title, true, audio, true,
                List.of(new Attachment(PHOTO, "a.png")), List.of(scenes), List.of(), List.of());
    }

    private static ScriptCard.Scene scene(String narration, String source, UUID uploadId, String picture) {
        return new ScriptCard.Scene("s1", narration, source, uploadId, picture);
    }

    private static void refused(ScriptCard card, String... fields) {
        assertThatThrownBy(() -> ScriptPlan.of(card)).isInstanceOfSatisfying(ChatProblemException.class, e -> {
            assertThat(e.code()).isEqualTo("chat-card-invalid");
            assertThat(e.fieldErrors()).containsOnlyKeys(fields);
        });
    }

    @Test
    void aSceneSendsOnlyThePictureSourceItUsesWithItsTextsStripped() {
        ComposedVideoPlan plan = ScriptPlan.of(card(" Quán ", "VOICE_MALE",
                scene(" Mở cửa ", "photo", PHOTO, "an unused description"),
                scene("Mời ghé", "ai", PHOTO, " a cafe ")));

        assertThat(plan.title()).isEqualTo("Quán");
        assertThat(plan.audio()).isEqualTo(ComposedVideoPlan.Audio.VOICE_MALE);
        assertThat(plan.scenes()).containsExactly(new ComposedVideoPlan.Scene("Mở cửa", PHOTO, null),
                new ComposedVideoPlan.Scene("Mời ghé", null, "a cafe"));
    }

    @Test
    void aSilentCardSendsNoNarrationHoweverLongTheStoredOneIs() {
        ComposedVideoPlan plan = ScriptPlan.of(card("Quán", "NONE", scene("a".repeat(301), "ai", null, "a cafe"),
                scene("", "photo", PHOTO, "")));

        assertThat(plan.scenes()).extracting(ComposedVideoPlan.Scene::narration).containsExactly("", "");
    }

    @Test
    void aScriptThatCannotRunYetNamesTheTitleOrTheScenes() {
        ScriptCard.Scene ready = scene("Mở cửa", "ai", null, "a cafe");
        refused(card(" ", "NONE", ready), "title");
        refused(card("Quán", "VOICE_FEMALE", scene(" ", "ai", null, "a cafe")), "scenes");
        refused(card("Quán", "VOICE_FEMALE", scene("a".repeat(301), "ai", null, "a cafe")), "scenes");
        refused(card("Quán", "NONE", scene("", "ai", PHOTO, " ")), "scenes");
        refused(card("Quán", "NONE", scene("", "photo", null, "a cafe")), "scenes");
        refused(card("", "NONE", scene("", "photo", null, "")), "title", "scenes");
    }
}
