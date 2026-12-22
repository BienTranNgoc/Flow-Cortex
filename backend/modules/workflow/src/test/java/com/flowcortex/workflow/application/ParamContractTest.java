package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import java.util.List;
import org.junit.jupiter.api.Test;

/** {@link ParamContract} and the startup refusals of {@link ParamField} and {@link StepParamSchema}. */
class ParamContractTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SMILEY_PAIR = "😀😀";

    private static List<String> check(StepParamSchema schema, String config) {
        try {
            return ParamContract.violations(schema, JSON.readTree(config));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static StepParamSchema qualitySchema() {
        return StepParamSchema.closed(ParamField.choice("quality", List.of("low", "high")));
    }

    private static StepParamSchema countSchema() {
        return StepParamSchema.closed(ParamField.integer("count").between(1, 5));
    }

    @Test
    void aValueOutsideTheChoicesIsNotInList() {
        assertThat(check(qualitySchema(), "{\"quality\":\"ultra\"}")).containsExactly("quality: NOT_IN_LIST (low, high)");
        assertThat(check(qualitySchema(), "{\"quality\":\"low\"}")).isEmpty();
    }

    @Test
    void anIntegerIsInRangeAtItsBoundsAndOutOfRangeBeyondThem() {
        assertThat(check(countSchema(), "{\"count\":1}")).isEmpty();
        assertThat(check(countSchema(), "{\"count\":5}")).isEmpty();
        assertThat(check(countSchema(), "{\"count\":0}")).containsExactly("count: OUT_OF_RANGE (1..5)");
        assertThat(check(countSchema(), "{\"count\":6}")).containsExactly("count: OUT_OF_RANGE (1..5)");
    }

    @Test
    void aBoundOnOneSideNamesThatSide() {
        StepParamSchema atLeast = StepParamSchema.closed(new ParamField("n", ParamField.Kind.NUMBER, false, null,
                java.math.BigDecimal.ONE, null, null, null, null, null, null));

        assertThat(check(atLeast, "{\"n\":0.5}")).containsExactly("n: OUT_OF_RANGE (at least 1)");
        assertThat(check(atLeast, "{\"n\":1.5}")).isEmpty();
    }

    @Test
    void aStringAndFractionsAreWrongTypeForAnInteger() {
        assertThat(check(countSchema(), "{\"count\":\"3\"}")).containsExactly("count: WRONG_TYPE (integer)");
        assertThat(check(countSchema(), "{\"count\":2.5}")).containsExactly("count: WRONG_TYPE (integer)");
        assertThat(check(countSchema(), "{\"count\":2.0000001}")).containsExactly("count: WRONG_TYPE (integer)");
        assertThat(check(countSchema(), "{\"count\":true}")).containsExactly("count: WRONG_TYPE (integer)");
    }

    @Test
    void aWholeNumberWrittenWithAFractionPartIsAnInteger() {
        assertThat(check(countSchema(), "{\"count\":3.0}")).isEmpty();
        assertThat(check(countSchema(), "{\"count\":5.0}")).isEmpty();
        assertThat(check(countSchema(), "{\"count\":6.0}")).containsExactly("count: OUT_OF_RANGE (1..5)");
        assertThat(check(countSchema(), "{\"count\":2.5}")).containsExactly("count: WRONG_TYPE (integer)");
    }

    @Test
    void aNullOnAnOptionalFieldIsAbsentAndOnARequiredFieldIsRequired() {
        StepParamSchema schema = StepParamSchema.closed(ParamField.integer("count").between(1, 5),
                ParamField.text("name").asRequired(), ParamField.object("box", false,
                        ParamField.number("w").asRequired(), ParamField.bool("on")),
                ParamField.list("items", false, ParamField.integer("n").asRequired(), ParamField.text("t")));

        assertThat(check(schema, "{\"name\":\"a\",\"count\":null,\"box\":null,\"items\":null}")).isEmpty();
        assertThat(check(schema, "{\"name\":\"a\",\"box\":{\"w\":1,\"on\":null}}")).isEmpty();
        assertThat(check(schema, "{\"name\":\"a\",\"items\":[{\"n\":1,\"t\":null}]}")).isEmpty();
        assertThat(check(schema, "{\"name\":null}")).containsExactly("name: REQUIRED");
        assertThat(check(schema, "{\"name\":\"a\",\"box\":{\"w\":null}}")).containsExactly("box.w: REQUIRED");
        assertThat(check(schema, "{\"name\":\"a\",\"items\":[{\"n\":null}]}")).containsExactly("items[0].n: REQUIRED");
        assertThat(check(schema, "{\"name\":\"a\",\"items\":[null]}")).containsExactly("items[0]: WRONG_TYPE (object)");
    }

    @Test
    void anEmptyStringOnAnOptionalNumberIsAbsentAndOnAnOptionalTextIsText() {
        StepParamSchema schema = StepParamSchema.closed(ParamField.integer("n").between(1, 5),
                ParamField.number("x"), ParamField.text("t"), ParamField.integer("r").asRequired());

        assertThat(check(schema, "{\"r\":1,\"n\":\"\",\"x\":\"\",\"t\":\"\"}")).isEmpty();
        assertThat(check(schema, "{\"r\":\"\"}")).containsExactly("r: WRONG_TYPE (integer)");
        assertThat(check(schema, "{\"r\":1,\"n\":\"a\"}")).containsExactly("n: WRONG_TYPE (integer)");
    }

    @Test
    void anEmptyStringOnAnOptionalChoiceIsAbsentButOnARequiredChoiceIsNotInList() {
        StepParamSchema schema = StepParamSchema.closed(ParamField.choice("quality", List.of("low", "high")),
                ParamField.choice("mode", List.of("a", "b")).asRequired());

        assertThat(check(schema, "{\"mode\":\"a\",\"quality\":\"\"}")).isEmpty();
        assertThat(check(schema, "{\"mode\":\"\"}")).containsExactly("mode: NOT_IN_LIST (a, b)");
        assertThat(check(schema, "{\"mode\":\"a\",\"quality\":\"x\"}")).containsExactly("quality: NOT_IN_LIST (low, high)");
    }

    @Test
    void aNumberTakesAFractionAndABooleanOnlyABoolean() {
        StepParamSchema schema = StepParamSchema.closed(new ParamField("ratio", ParamField.Kind.NUMBER, false, null,
                null, null, null, null, null, null, null), ParamField.bool("flag"));

        assertThat(check(schema, "{\"ratio\":2.5,\"flag\":true}")).isEmpty();
        assertThat(check(schema, "{\"ratio\":\"2\",\"flag\":\"true\"}"))
                .containsExactly("ratio: WRONG_TYPE (number)", "flag: WRONG_TYPE (boolean)");
    }

    @Test
    void aClosedSchemaRefusesAnUnknownKeyAndAnOpenOneAllowsIt() {
        ParamField quality = ParamField.choice("quality", List.of("low", "high"));

        assertThat(check(StepParamSchema.closed(quality), "{\"extra\":1}")).containsExactly("extra: UNKNOWN_KEY");
        assertThat(check(StepParamSchema.open(quality), "{\"extra\":1}")).isEmpty();
    }

    @Test
    void anUnknownKeyIsListedBeforeTheFieldFaultsAndIsShortened() {
        String longKey = "k".repeat(60);

        assertThat(check(qualitySchema(), "{\"quality\":\"x\",\"" + longKey + "\":1}"))
                .containsExactly("k".repeat(40) + "...: UNKNOWN_KEY", "quality: NOT_IN_LIST (low, high)");
    }

    @Test
    void theModelAndTierPinKeysAreNeverUnknown() {
        assertThat(check(qualitySchema(), "{\"model\":\"seedance\",\"tier\":\"standard\"}")).isEmpty();
    }

    @Test
    void aRequiredFieldThatIsAbsentFailsAndAnEmptyConfigIsAnEmptyObject() {
        StepParamSchema schema = StepParamSchema.closed(ParamField.text("prompt").asRequired());

        assertThat(check(schema, "{}")).containsExactly("prompt: REQUIRED");
        assertThat(ParamContract.violations(schema, null)).containsExactly("prompt: REQUIRED");
        assertThat(ParamContract.violations(schema, JSON.nullNode())).containsExactly("prompt: REQUIRED");
    }

    @Test
    void aConfigThatIsNotAnObjectIsWrongType() {
        assertThat(check(qualitySchema(), "[1]")).containsExactly("config: WRONG_TYPE (object)");
    }

    @Test
    void textLengthCountsCodePoints() {
        StepParamSchema schema = StepParamSchema.closed(ParamField.text("note").withMaxLength(2));

        assertThat(SMILEY_PAIR.length()).isEqualTo(4);
        assertThat(check(schema, "{\"note\":\"" + SMILEY_PAIR + "\"}")).isEmpty();
        assertThat(check(schema, "{\"note\":\"" + SMILEY_PAIR + "😀\"}"))
                .containsExactly("note: TOO_LONG (max 2)");
    }

    @Test
    void textListAndMapLimitsAreCheckedTogether() {
        StepParamSchema schema = StepParamSchema.closed(ParamField.text("title").withMaxLength(10),
                new ParamField("tags", ParamField.Kind.LIST, false, null, null, null, null, 2, null, null, null),
                ParamField.map("headers").withMaxItems(1));

        assertThat(check(schema, "{\"title\":\"12345678901\",\"tags\":[1,2,3],\"headers\":{\"a\":1,\"b\":2}}"))
                .containsExactly("title: TOO_LONG (max 10)", "tags: TOO_MANY (max 2)", "headers: TOO_MANY (max 1)");
        assertThat(check(schema, "{\"title\":\"1234567890\",\"tags\":[1,2],\"headers\":{\"a\":1}}")).isEmpty();
    }

    @Test
    void aListAndAMapMustBeAnArrayAndAnObject() {
        StepParamSchema schema = StepParamSchema.closed(
                new ParamField("tags", ParamField.Kind.LIST, false, null, null, null, null, null, null, null, null),
                ParamField.map("headers"));

        assertThat(check(schema, "{\"tags\":{},\"headers\":[]}"))
                .containsExactly("tags: WRONG_TYPE (list)", "headers: WRONG_TYPE (map)");
    }

    @Test
    void aNestedObjectFieldIsCheckedUnderADottedPath() {
        StepParamSchema schema = StepParamSchema.closed(ParamField.object("child", true,
                ParamField.choice("type", List.of("echo", "fail")).asRequired(), ParamField.object("config", false)));

        assertThat(check(schema, "{\"child\":{\"type\":\"teleport\"}}")).containsExactly("child.type: NOT_IN_LIST (echo, fail)");
        assertThat(check(schema, "{\"child\":{}}")).containsExactly("child.type: REQUIRED");
        assertThat(check(schema, "{\"child\":{\"type\":\"echo\",\"x\":1}}")).containsExactly("child.x: UNKNOWN_KEY");
        assertThat(check(schema, "{\"child\":{\"type\":\"echo\",\"config\":{\"anything\":[1]}}}")).isEmpty();
        assertThat(check(schema, "{\"child\":\"echo\"}")).containsExactly("child: WRONG_TYPE (object)");
    }

    @Test
    void modelAndTierAreOnlySkippedAtTheTopLevel() {
        StepParamSchema schema = StepParamSchema.closed(ParamField.object("child", true));

        assertThat(check(schema, "{\"child\":{\"model\":\"x\"}}")).containsExactly("child.model: UNKNOWN_KEY");
    }

    @Test
    void aJsonFieldTakesAnyValueIncludingNull() {
        StepParamSchema schema = StepParamSchema.closed(ParamField.json("body"));

        assertThat(check(schema, "{\"body\":null}")).isEmpty();
        assertThat(check(schema, "{\"body\":[1,{\"a\":2}]}")).isEmpty();
    }

    @Test
    void theFirstFailingRuleOfAFieldWinsAndTheValueIsNeverEchoed() {
        StepParamSchema schema = StepParamSchema.closed(ParamField.text("secret").withMaxLength(3));

        assertThat(check(schema, "{\"secret\":\"token-abc-123\"}")).containsExactly("secret: TOO_LONG (max 3)");
        assertThat(check(schema, "{\"secret\":123456}")).containsExactly("secret: WRONG_TYPE (text)");
        assertThat(check(qualitySchema(), "{\"quality\":\"token-abc-123\"}")).noneMatch(m -> m.contains("token"));
    }

    @Test
    void aChoiceThatIsNotTextIsWrongTypeBeforeNotInList() {
        assertThat(check(qualitySchema(), "{\"quality\":3}")).containsExactly("quality: WRONG_TYPE (text)");
    }

    @Test
    void anUndeclaredSchemaChecksNothing() {
        assertThat(check(StepParamSchema.undeclared(), "{\"anything\":[1,2]}")).isEmpty();
        assertThat(check(StepParamSchema.undeclared(), "[1]")).isEmpty();
    }

    @Test
    void aSchemaDeclaringAPinKeyIsRefusedNamingTheKey() {
        assertThatThrownBy(() -> StepParamSchema.closed(ParamField.text("model")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'model'");
        assertThatThrownBy(() -> StepParamSchema.open(ParamField.choice("tier", List.of("cheap"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'tier'");
    }

    @Test
    void aChoiceWithoutChoicesIsRefused() {
        assertThatThrownBy(() -> ParamField.choice("quality", List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'quality'");
        assertThatThrownBy(() -> new ParamField("quality", ParamField.Kind.CHOICE, false, null, null, null, null,
                null, null, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMinAboveItsMaxIsRefused() {
        assertThatThrownBy(() -> ParamField.integer("count").between(5, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'count'");
    }

    @Test
    void aDefaultOutsideItsBoundsOrChoicesIsRefused() {
        assertThatThrownBy(() -> ParamField.integer("count").between(1, 5).withDefault(6))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'count'");
        assertThatThrownBy(() -> ParamField.choice("quality", List.of("low", "high")).withDefault("ultra"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'quality'");
        assertThatThrownBy(() -> ParamField.text("note").withMaxLength(2).withDefault("abc"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.bool("flag").withDefault("yes"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(ParamField.integer("count").between(1, 5).withDefault(5).defaultValue()).isEqualTo(5);
    }

    @Test
    void aDuplicateKeyIsRefused() {
        assertThatThrownBy(() -> StepParamSchema.closed(ParamField.text("a"), ParamField.bool("a")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'a'");
    }

    @Test
    void anUndeclaredSchemaCannotCarryFields() {
        assertThatThrownBy(() -> new StepParamSchema(false, false, List.of(ParamField.text("a"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(StepParamSchema.undeclared().declared()).isFalse();
    }

    private static StepParamSchema regionsSchema(boolean closedItems) {
        return StepParamSchema.open(ParamField.list("regions", closedItems,
                ParamField.integer("x").asRequired().between(0, 10), ParamField.text("label")).withMaxItems(2));
    }

    @Test
    void aListWithItemFieldsRefusesAnItemThatIsNotAnObject() {
        assertThat(check(regionsSchema(false), "{\"regions\":[\"a\"]}"))
                .containsExactly("regions[0]: WRONG_TYPE (object)");
        assertThat(check(regionsSchema(false), "{\"regions\":[{\"x\":1},5]}"))
                .containsExactly("regions[1]: WRONG_TYPE (object)");
    }

    @Test
    void aListItemMissingARequiredKeyNamesTheItemAndTheKey() {
        assertThat(check(regionsSchema(false), "{\"regions\":[{\"x\":1},{\"label\":\"b\"}]}"))
                .containsExactly("regions[1].x: REQUIRED");
    }

    @Test
    void aListItemValueOutsideItsBoundIsOutOfRangeWithoutEchoingIt() {
        assertThat(check(regionsSchema(false), "{\"regions\":[{\"x\":11}]}"))
                .containsExactly("regions[0].x: OUT_OF_RANGE (0..10)");
    }

    @Test
    void aClosedListItemRefusesAnUnknownKeyAndAnOpenOneAllowsIt() {
        assertThat(check(regionsSchema(true), "{\"regions\":[{\"x\":1,\"extra\":2}]}"))
                .containsExactly("regions[0].extra: UNKNOWN_KEY");
        assertThat(check(regionsSchema(false), "{\"regions\":[{\"x\":1,\"extra\":2}]}")).isEmpty();
    }

    @Test
    void maxItemsIsCheckedBeforeTheItems() {
        assertThat(check(regionsSchema(false), "{\"regions\":[\"a\",\"b\",\"c\"]}"))
                .containsExactly("regions: TOO_MANY (max 2)");
    }

    @Test
    void aListWithoutItemFieldsStillTakesAnyItems() {
        StepParamSchema plain = StepParamSchema.open(ParamField.list("tags", false));

        assertThat(check(plain, "{\"tags\":[1,\"a\",{}]}")).isEmpty();
    }

    @Test
    void aListFieldRefusesItemFieldsTogetherWithChoicesAndItemFieldsOnOtherKinds() {
        assertThatThrownBy(() -> new ParamField("l", ParamField.Kind.LIST, false, List.of("a"), null, null, null,
                null, null, null, List.of(ParamField.text("x")))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'l'");
        assertThatThrownBy(() -> new ParamField("t", ParamField.Kind.TEXT, false, null, null, null, null, null,
                null, null, List.of(ParamField.text("x")))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'t'");
    }

    @Test
    void theViolationsOfANodeAreReadFromTheSameJsonTree() {
        JsonNode node = JSON.createObjectNode().put("count", 9);

        assertThat(ParamContract.violations(countSchema(), node)).containsExactly("count: OUT_OF_RANGE (1..5)");
    }
}
