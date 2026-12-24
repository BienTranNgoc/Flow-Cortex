package com.flowcortex.workflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.workflow.api.ComposedVideoPlan.Audio;
import com.flowcortex.workflow.api.ComposedVideoPlan.Scene;
import jakarta.validation.ConstraintViolationException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class ComposedVideoPlanTest {

    private static final UUID PHOTO = UUID.randomUUID();

    @ParameterizedTest
    @ValueSource(ints = {1, 6})
    void oneToSixScenesAreAccepted(int count) {
        assertThat(plan(Audio.VOICE_FEMALE, Collections.nCopies(count, prompted("Xin chào"))).scenes())
                .hasSize(count);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 7})
    void noSceneAndSevenScenesAreRefusedNamingScenes(int count) {
        assertRefused(() -> plan(Audio.VOICE_FEMALE, Collections.nCopies(count, prompted("Xin chào"))), "scenes");
    }

    @Test
    void aNarrationOf300CharactersIsAcceptedAnd301IsRefused() {
        assertThat(plan(Audio.VOICE_MALE, List.of(prompted("a".repeat(300)))).scenes()).hasSize(1);

        assertRefused(() -> plan(Audio.VOICE_MALE, List.of(prompted("a".repeat(301)))), "scenes[0].narration");
    }

    @Test
    void aSceneWithAPhotoAndAPromptIsRefusedNamingThatScene() {
        Scene both = new Scene("Xin chào", PHOTO, "A cafe");

        assertRefused(() -> plan(Audio.NONE, List.of(prompted("một"), both)), "scenes[1].");
    }

    @Test
    void aSceneWithNeitherAPhotoNorAPromptIsRefused() {
        assertRefused(() -> plan(Audio.NONE, List.of(new Scene("Xin chào", null, null))), "scenes[0].");
        assertRefused(() -> plan(Audio.NONE, List.of(new Scene("Xin chào", null, "   "))), "scenes[0].");
    }

    @Test
    void aPromptOf2000CharactersIsAcceptedAnd2001IsRefused() {
        assertThat(plan(Audio.NONE, List.of(new Scene("", null, "a".repeat(2000)))).scenes()).hasSize(1);

        assertRefused(() -> plan(Audio.NONE, List.of(new Scene("", null, "a".repeat(2001)))), "scenes[0].prompt");
    }

    @ParameterizedTest
    @EnumSource(value = Audio.class, names = {"VOICE_FEMALE", "VOICE_MALE"})
    void aBlankNarrationIsRefusedWhenAVoiceReads(Audio audio) {
        assertRefused(() -> plan(audio, List.of(prompted("  "))), "scenes[0].narration");
        assertRefused(() -> plan(audio, List.of(prompted(null))), "scenes[0].narration");
    }

    @Test
    void aBlankNarrationIsAcceptedWithoutAVoice() {
        assertThat(plan(Audio.NONE, List.of(prompted(null))).scenes().getFirst().narration()).isEmpty();
    }

    @Test
    void oneUploadMayFillTwoScenes() {
        Scene photo = new Scene("Xin chào", PHOTO, null);

        assertThat(plan(Audio.VOICE_FEMALE, List.of(photo, photo)).scenes()).containsExactly(photo, photo);
    }

    @Test
    void theTitleTakes1To120CharactersWithoutControlCharacters() {
        List<Scene> scenes = List.of(prompted("Xin chào"));
        assertThat(ComposedVideoPlan.of(" Quán ", Audio.NONE, scenes).title()).isEqualTo("Quán");
        assertThat(ComposedVideoPlan.of("a".repeat(120), Audio.NONE, scenes).title()).hasSize(120);

        for (String title : new String[] {null, " ", "a".repeat(121), "a\tb"}) {
            assertRefused(() -> ComposedVideoPlan.of(title, Audio.NONE, scenes), "title");
        }
    }

    @Test
    void aNulCharacterIsRefusedAndALineBreakIsAccepted() {
        assertRefused(() -> plan(Audio.NONE, List.of(prompted("a\0b"))), "scenes[0].narration");
        assertRefused(() -> plan(Audio.NONE, List.of(new Scene("", null, "a\0b"))), "scenes[0].prompt");
        assertThat(plan(Audio.NONE, List.of(new Scene("a\nb", null, "a\nb"))).scenes()).hasSize(1);
    }

    @Test
    void aPlanWithoutAudioIsRefused() {
        assertRefused(() -> plan(null, List.of(prompted("Xin chào"))), "audio");
    }

    private static Scene prompted(String narration) {
        return new Scene(narration, null, "A small cafe");
    }

    private static ComposedVideoPlan plan(Audio audio, List<Scene> scenes) {
        return ComposedVideoPlan.of("Quán", audio, scenes);
    }

    private static void assertRefused(ThrowingCallable call, String field) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ConstraintViolationException.class,
                refused -> assertThat(refused.getConstraintViolations())
                        .anyMatch(violation -> violation.getPropertyPath().toString().startsWith(field)));
    }
}
