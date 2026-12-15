package com.flowcortex.entity.domain;

import static com.flowcortex.entity.domain.SceneClass.BRAND;
import static com.flowcortex.entity.domain.SceneClass.CHARACTER;
import static com.flowcortex.entity.domain.SceneClass.LOCATION;
import static com.flowcortex.entity.domain.SceneClass.OBJECT;
import static com.flowcortex.entity.domain.SceneClass.STYLE;
import static com.flowcortex.entity.domain.ValueType.AUDIO;
import static com.flowcortex.entity.domain.ValueType.IMAGE;
import static com.flowcortex.entity.domain.ValueType.TEXT;
import static com.flowcortex.entity.domain.ValueType.VIDEO;
import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.entity.domain.ItemFunctionCatalog.Row;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The catalog answers from its rows alone: the class, the code and the value type, never a label. */
class ItemFunctionCatalogTest {

    private static Row row(SceneClass sceneClass, String code, int sort, ValueType first, ValueType... more) {
        return new Row(sceneClass, code, EnumSet.of(first, more), false, sort);
    }

    /** The seed rows of the catalog table. */
    static List<Row> seedRows() {
        return List.of(
                row(CHARACTER, "face", 10, IMAGE),
                row(CHARACTER, "full_body", 11, IMAGE),
                row(CHARACTER, "angles", 12, IMAGE),
                row(CHARACTER, "outfit", 13, IMAGE),
                row(CHARACTER, "expression", 14, IMAGE),
                row(CHARACTER, "motion", 15, VIDEO),
                row(CHARACTER, "character_sheet", 16, IMAGE),
                new Row(CHARACTER, "voice", EnumSet.of(AUDIO), true, 20),
                row(CHARACTER, "look_text", 30, TEXT),
                row(CHARACTER, "persona_text", 31, TEXT),
                row(CHARACTER, "rules_text", 32, TEXT),
                row(LOCATION, "wide", 10, IMAGE, VIDEO),
                row(LOCATION, "detail", 11, IMAGE),
                row(LOCATION, "mood", 12, IMAGE),
                row(LOCATION, "plan", 13, IMAGE),
                row(LOCATION, "ambience", 20, AUDIO),
                row(LOCATION, "look_text", 30, TEXT),
                row(LOCATION, "rules_text", 31, TEXT),
                row(OBJECT, "hero", 10, IMAGE),
                row(OBJECT, "angles", 11, IMAGE),
                row(OBJECT, "detail", 12, IMAGE),
                row(OBJECT, "scale", 13, IMAGE),
                row(OBJECT, "in_use", 14, IMAGE, VIDEO),
                row(OBJECT, "name_text", 30, TEXT),
                row(OBJECT, "spec_text", 31, TEXT),
                row(OBJECT, "selling_text", 32, TEXT),
                row(OBJECT, "link_text", 33, TEXT),
                row(STYLE, "reference_frame", 10, IMAGE, VIDEO),
                row(STYLE, "palette", 11, IMAGE, TEXT),
                row(STYLE, "lighting", 12, IMAGE),
                row(STYLE, "look_text", 30, TEXT),
                row(STYLE, "rules_text", 31, TEXT),
                row(BRAND, "logo", 10, IMAGE),
                row(BRAND, "end_card", 11, IMAGE),
                row(BRAND, "palette", 12, IMAGE, TEXT),
                row(BRAND, "jingle", 20, AUDIO),
                row(BRAND, "tone_text", 30, TEXT),
                row(BRAND, "about_text", 31, TEXT),
                row(BRAND, "audience_text", 32, TEXT),
                row(BRAND, "rules_text", 33, TEXT),
                row(BRAND, "link_text", 34, TEXT));
    }

    static ItemFunctionCatalog seed() {
        return new ItemFunctionCatalog(seedRows());
    }

    @Test
    void functionOfTheClassIsOk() {
        assertThat(seed().check("face", IMAGE, CHARACTER)).isEmpty();
        assertThat(seed().check("voice", AUDIO, CHARACTER)).isEmpty();
    }

    @Test
    void functionOfAnotherClassIsAMismatch() {
        assertThat(seed().check("hero", IMAGE, CHARACTER)).contains(ItemErrorCode.FUNCTION_CLASS_MISMATCH);
    }

    @Test
    void functionOfAnotherValueTypeIsUnknown() {
        assertThat(seed().check("face", TEXT, null)).contains(ItemErrorCode.FUNCTION_UNKNOWN);
        assertThat(seed().check("face", TEXT, CHARACTER)).contains(ItemErrorCode.FUNCTION_UNKNOWN);
    }

    @Test
    void entityWithoutClassAcceptsAnyFittingFunction() {
        assertThat(seed().check("hero", IMAGE, null)).isEmpty();
        assertThat(seed().check("wing", IMAGE, null)).contains(ItemErrorCode.FUNCTION_UNKNOWN);
    }

    @Test
    void codeSharedByClassesFitsEachOfThem() {
        assertThat(seed().check("rules_text", TEXT, BRAND)).isEmpty();
        assertThat(seed().check("rules_text", TEXT, OBJECT)).contains(ItemErrorCode.FUNCTION_CLASS_MISMATCH);
    }

    @Test
    void allIsOrderedByClassThenSortThenCode() {
        List<Row> shuffled = new ArrayList<>(seedRows());
        Collections.reverse(shuffled);
        shuffled.add(row(CHARACTER, "aaa_tie", 10, IMAGE));
        List<Row> all = new ItemFunctionCatalog(shuffled).all();

        assertThat(all).hasSize(42);
        assertThat(all.get(0).code()).isEqualTo("aaa_tie");
        assertThat(all.get(1).code()).isEqualTo("face");
        assertThat(all.stream().map(Row::sceneClass).distinct().toList())
                .containsExactly(CHARACTER, LOCATION, OBJECT, STYLE, BRAND);
        assertThat(all.stream().filter(r -> r.sceneClass() == OBJECT).map(Row::sort).toList()).isSorted();
    }

    @Test
    void seedHoldsFortyOneRowsWithTheNarrowedVoice() {
        List<Row> all = seed().all();

        assertThat(all).hasSize(41);
        assertThat(all.getFirst().sceneClass()).isEqualTo(CHARACTER);
        assertThat(all.getFirst().code()).isEqualTo("face");
        Optional<Row> voice = all.stream().filter(r -> r.code().equals("voice")).findFirst();
        assertThat(voice).isPresent();
        assertThat(voice.get().valueTypes()).containsExactly(AUDIO);
        assertThat(voice.get().voice()).isTrue();
    }

    @Test
    void existsAnswersForAnyClass() {
        assertThat(seed().exists("hero")).isTrue();
        assertThat(seed().exists("wing")).isFalse();
    }
}
