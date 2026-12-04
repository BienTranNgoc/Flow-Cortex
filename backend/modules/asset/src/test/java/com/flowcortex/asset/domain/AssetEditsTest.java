package com.flowcortex.asset.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.asset.domain.AssetEdits.Action;
import com.flowcortex.asset.domain.AssetEdits.Bulk;
import com.flowcortex.asset.domain.AssetEdits.Patch;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AssetEditsTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }

    private static void assertRejects(Runnable parse, String parameter) {
        assertThatThrownBy(parse::run)
                .isInstanceOfSatisfying(AssetRequestRejected.class,
                        rejected -> assertThat(rejected.parameter()).isEqualTo(parameter));
    }

    private static String quoted(String value) {
        return MAPPER.writeValueAsString(value);
    }

    private static String idsOf(int count) {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(quoted(new UUID(1L, i).toString()));
        }
        return "[" + String.join(",", ids) + "]";
    }

    @Test
    void titleIsNfcCollapsedAndTrimmed() {
        String decomposed = "  Áo   thun\t ";

        Patch patch = AssetEdits.parsePatch(json("{\"title\": " + quoted(decomposed) + "}"));

        assertThat(patch.title()).contains("Áo thun");
    }

    @Test
    void titleBlankNullOrNotStringIsRejectedNamingTitle() {
        for (String body : List.of("{\"title\": \"   \"}", "{\"title\": \"\"}", "{\"title\": \"  \"}",
                "{\"title\": null}", "{\"title\": 7}", "{\"title\": [\"a\"]}", "{\"title\": {}}")) {
            assertRejects(() -> AssetEdits.parsePatch(json(body)), "title");
        }
    }

    @Test
    void titleOf200CodePointsPassesAnd201IsRejected() {
        String emoji = "😀";

        Patch ok = AssetEdits.parsePatch(json("{\"title\": " + quoted(emoji.repeat(200)) + "}"));

        assertThat(ok.title().orElseThrow().codePointCount(0, ok.title().orElseThrow().length())).isEqualTo(200);
        assertRejects(() -> AssetEdits.parsePatch(json("{\"title\": " + quoted(emoji.repeat(201)) + "}")), "title");
    }

    @Test
    void favoriteMustBeBoolean() {
        assertThat(AssetEdits.parsePatch(json("{\"favorite\": true}")).favorite()).contains(true);
        assertThat(AssetEdits.parsePatch(json("{\"favorite\": false}")).favorite()).contains(false);
        for (String body : List.of("{\"favorite\": \"yes\"}", "{\"favorite\": 1}", "{\"favorite\": null}")) {
            assertRejects(() -> AssetEdits.parsePatch(json(body)), "favorite");
        }
    }

    @Test
    void tagLabelsAreNfcCollapsedAndTrimmedInRequestOrder() {
        String body = "{\"tags\": [" + quoted(" Mùa   hè ") + ", " + quoted("mua he") + ", "
                + quoted("é") + ", " + quoted("Sale") + ", " + quoted("sale") + "]}";

        Patch patch = AssetEdits.parsePatch(json(body));

        assertThat(patch.tags()).contains(List.of("Mùa hè", "mua he", "é", "Sale", "sale"));
    }

    @Test
    void tagLabelOutside1To40IsRejectedNamingTags() {
        String emoji = "😀";

        assertThat(AssetEdits.parsePatch(json("{\"tags\": [" + quoted(emoji.repeat(40)) + "]}")).tags()).isPresent();
        assertRejects(() -> AssetEdits.parsePatch(json("{\"tags\": [" + quoted(emoji.repeat(41)) + "]}")), "tags");
        assertRejects(() -> AssetEdits.parsePatch(json("{\"tags\": [\"ok\", \"  \"]}")), "tags");
        assertRejects(() -> AssetEdits.parsePatch(json("{\"tags\": [\"\"]}")), "tags");
    }

    @Test
    void tagsNotAnArrayOfStringsIsRejected() {
        for (String body : List.of("{\"tags\": \"Sale\"}", "{\"tags\": null}", "{\"tags\": {\"a\": 1}}",
                "{\"tags\": [1]}", "{\"tags\": [\"a\", null]}", "{\"tags\": [[\"a\"]]}")) {
            assertRejects(() -> AssetEdits.parsePatch(json(body)), "tags");
        }
        assertThat(AssetEdits.parsePatch(json("{\"tags\": []}")).tags()).contains(List.of());
    }

    @Test
    void absentFieldsStayAbsent() {
        Patch patch = AssetEdits.parsePatch(json("{\"favorite\": true, \"unknown\": 3}"));

        assertThat(patch.title()).isEmpty();
        assertThat(patch.tags()).isEmpty();
        assertThat(patch.favorite()).contains(true);
        Patch empty = AssetEdits.parsePatch(json("{}"));
        assertThat(empty.title()).isEmpty();
        assertThat(empty.favorite()).isEmpty();
        assertThat(empty.tags()).isEmpty();
    }

    @Test
    void patchBodyThatIsNotAnObjectIsRejectedNamingBody() {
        for (String body : List.of("[]", "\"text\"", "null", "7")) {
            assertRejects(() -> AssetEdits.parsePatch(json(body)), "body");
        }
        assertRejects(() -> AssetEdits.parsePatch(null), "body");
    }

    @Test
    void bulkIdsMustBe1To200Uuids() {
        assertThat(AssetEdits.parseBulk(json("{\"ids\": " + idsOf(200) + ", \"action\": \"trash\"}")).ids())
                .hasSize(200);
        assertThat(AssetEdits.parseBulk(json("{\"ids\": " + idsOf(1) + ", \"action\": \"trash\"}")).ids())
                .hasSize(1);
        for (String ids : List.of(idsOf(0), idsOf(201), "[\"not-a-uuid\"]", "[\"1-1-1-1-1\"]", "[7]", "[null]",
                "\"" + new UUID(1L, 1L) + "\"", "null", "{}")) {
            assertRejects(() -> AssetEdits.parseBulk(json("{\"ids\": " + ids + ", \"action\": \"trash\"}")), "ids");
        }
        assertRejects(() -> AssetEdits.parseBulk(json("{\"action\": \"trash\"}")), "ids");
    }

    @Test
    void bulkIdsDropRepeatsCaseInsensitivelyKeepingFirst() {
        UUID first = UUID.fromString("0a0b0c0d-1111-2222-3333-444455556666");
        UUID second = UUID.fromString("ffffffff-1111-2222-3333-444455556666");
        String body = "{\"ids\": [\"" + second + "\", \"" + first.toString().toUpperCase() + "\", \""
                + second.toString().toUpperCase() + "\", \"" + first + "\"], \"action\": \"favorite\"}";

        Bulk bulk = AssetEdits.parseBulk(json(body));

        assertThat(bulk.ids()).containsExactly(second, first);
    }

    @Test
    void bulkUnknownOrMissingActionIsRejected() {
        for (String action : List.of("\"archive\"", "\"TRASH\"", "\"\"", "null", "3")) {
            assertRejects(() -> AssetEdits.parseBulk(json("{\"ids\": " + idsOf(1) + ", \"action\": " + action + "}")),
                    "action");
        }
        assertRejects(() -> AssetEdits.parseBulk(json("{\"ids\": " + idsOf(1) + "}")), "action");
        for (Action action : Action.values()) {
            String name = action.name().toLowerCase();
            Bulk bulk = AssetEdits.parseBulk(json(
                    "{\"ids\": " + idsOf(1) + ", \"action\": \"" + name + "\", \"tag\": \"Sale\"}"));
            assertThat(bulk.action()).isEqualTo(action);
        }
    }

    @Test
    void bulkTagRequiredForTagAndUntagOnly() {
        for (String action : List.of("tag", "untag")) {
            String prefix = "{\"ids\": " + idsOf(1) + ", \"action\": \"" + action + "\"";
            assertRejects(() -> AssetEdits.parseBulk(json(prefix + "}")), "tag");
            assertRejects(() -> AssetEdits.parseBulk(json(prefix + ", \"tag\": null}")), "tag");
            assertRejects(() -> AssetEdits.parseBulk(json(prefix + ", \"tag\": 5}")), "tag");
            assertRejects(() -> AssetEdits.parseBulk(json(prefix + ", \"tag\": \"  \"}")), "tag");
            assertRejects(() -> AssetEdits.parseBulk(json(prefix + ", \"tag\": " + quoted("x".repeat(41)) + "}")),
                    "tag");
            assertThat(AssetEdits.parseBulk(json(prefix + ", \"tag\": " + quoted("  Mùa  hè ") + "}")).tag())
                    .isEqualTo("Mùa hè");
        }
        for (String action : List.of("favorite", "unfavorite", "trash")) {
            String prefix = "{\"ids\": " + idsOf(1) + ", \"action\": \"" + action + "\"";
            assertThat(AssetEdits.parseBulk(json(prefix + "}")).tag()).isNull();
            assertThat(AssetEdits.parseBulk(json(prefix + ", \"tag\": 5}")).tag()).isNull();
            assertThat(AssetEdits.parseBulk(json(prefix + ", \"tag\": \"  \"}")).tag()).isNull();
        }
    }

    @Test
    void bulkForceMustBeBoolean() {
        String prefix = "{\"ids\": " + idsOf(1) + ", \"action\": \"trash\"";

        assertThat(AssetEdits.parseBulk(json(prefix + "}")).force()).isFalse();
        assertThat(AssetEdits.parseBulk(json(prefix + ", \"force\": true}")).force()).isTrue();
        assertThat(AssetEdits.parseBulk(json(prefix + ", \"force\": false}")).force()).isFalse();
        for (String force : List.of("\"true\"", "1", "null", "[]")) {
            assertRejects(() -> AssetEdits.parseBulk(json(prefix + ", \"force\": " + force + "}")), "force");
        }
    }

    @Test
    void bulkBodyThatIsNotAnObjectIsRejectedNamingBody() {
        for (String body : List.of("[]", "\"text\"", "null")) {
            assertRejects(() -> AssetEdits.parseBulk(json(body)), "body");
        }
        assertRejects(() -> AssetEdits.parseBulk(null), "body");
    }
}
