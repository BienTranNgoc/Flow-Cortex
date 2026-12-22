package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.workflow.application.document.TableData;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** {@code table.compute} and {@code table.chart} from their config and input text to their output text. */
class TableStepExecutorTest {

    private static final String SALES = """
            [{"Món":"Phở","Khu":"A","Giá":45000,"SL":"2"},
             {"Món":"Bún","Khu":"B","Giá":"30000.5","SL":3},
             {"Món":"Ấm trà","Khu":"A","Giá":null,"SL":1},
             {"Món":"Cơm","Khu":"B","Giá":50000,"SL":null}]""";

    private static String run(String type, String input, String config) {
        return new TableStepExecutor(type).execute(new StepContext(UUID.randomUUID(), UUID.randomUUID(), 2, type,
                (short) 1, input, config, null));
    }

    private static String compute(String config) {
        return run("table.compute", SALES, config);
    }

    private static void assertFails(String type, String input, String config, String code, String message) {
        assertThatThrownBy(() -> run(type, input, config)).isInstanceOfSatisfying(StepFailedException.class, e -> {
            assertThat(e.code()).isEqualTo(code);
            assertThat(e).hasMessageContaining(message);
        });
    }

    @Test
    void filtersCompareNumbersAsNumbersAndAllMustHold() {
        assertThat(compute("""
                {"filters":[{"column":"Giá","op":"gt","value":"30000.4"},{"column":"Khu","op":"eq","value":"B"}]}"""))
                .isEqualTo("[{\"Món\":\"Bún\",\"Khu\":\"B\",\"Giá\":\"30000.5\",\"SL\":3},"
                        + "{\"Món\":\"Cơm\",\"Khu\":\"B\",\"Giá\":50000,\"SL\":null}]");
        assertThat(compute("{\"filters\":[{\"column\":\"Giá\",\"op\":\"empty\"}]}")).contains("Ấm trà")
                .doesNotContain("Phở");
        assertThat(compute("{\"filters\":[{\"column\":\"Món\",\"op\":\"contains\",\"value\":\"PH\"}]}"))
                .contains("Phở").doesNotContain("Bún");
        assertThat(compute("{\"filters\":[{\"column\":\"Món\",\"op\":\"eq\",\"value\":\"none\"}]}")).isEqualTo("[]");
    }

    @Test
    void theComputedColumnIsExactAndBlankWhereAnOperandIsBlank() {
        assertThat(compute("{\"computed\":{\"name\":\"Tổng\",\"expression\":\"[Giá] * SL\"}}"))
                .contains("\"SL\":\"2\",\"Tổng\":90000}").contains("\"SL\":3,\"Tổng\":90001.5}")
                .contains("\"SL\":1,\"Tổng\":null}").contains("\"SL\":null,\"Tổng\":null}");
    }

    @Test
    void groupsAreTotalledOverTheirFilledCells() {
        assertThat(compute("""
                {"groupBy":["Khu"],"aggregates":[{"fn":"sum","column":"Giá","as":"Tổng"},{"fn":"average","column":"SL"},
                 {"fn":"count","column":"Giá","as":"Có giá"},{"fn":"count"},{"fn":"min","column":"SL"},
                 {"fn":"max","column":"Giá"}]}""")).isEqualTo(
                "[{\"Khu\":\"A\",\"Tổng\":45000,\"average SL\":1.5,\"Có giá\":1,\"count\":2,\"min SL\":1,\"max Giá\":45000},"
                        + "{\"Khu\":\"B\",\"Tổng\":80000.5,\"average SL\":3,\"Có giá\":2,\"count\":2,\"min SL\":3,"
                        + "\"max Giá\":50000}]");
        assertThat(compute("{\"aggregates\":[{\"fn\":\"sum\",\"column\":\"SL\",\"as\":\"n\"}]}")).isEqualTo("[{\"n\":6}]");
    }

    @Test
    void sortingKeepsBlanksLastInBothDirectionsAndPutsVietnameseTextInOrder() {
        String column = "\"Món\":\"([^\"]+)\"";
        String byPrice = compute("{\"sort\":[{\"column\":\"Giá\",\"direction\":\"desc\"}],\"limit\":3}");
        String byName = compute("{\"sort\":[{\"column\":\"Món\"}]}");

        assertThat(java.util.regex.Pattern.compile(column).matcher(byPrice).results().map(m -> m.group(1)))
                .containsExactly("Cơm", "Phở", "Bún");
        assertThat(compute("{\"sort\":[{\"column\":\"Giá\"}]}")).endsWith(
                "{\"Món\":\"Ấm trà\",\"Khu\":\"A\",\"Giá\":null,\"SL\":1}]");
        assertThat(java.util.regex.Pattern.compile(column).matcher(byName).results().map(m -> m.group(1)))
                .containsExactly("Ấm trà", "Bún", "Cơm", "Phở");
    }

    @Test
    void theOutputIsATableTheNextStepReads() {
        String chart = run("table.chart", compute("{\"groupBy\":[\"Khu\"],\"aggregates\":[{\"fn\":\"count\"}]}"),
                "{\"type\":\"pie\",\"title\":\"Theo khu\",\"label\":\"Khu\",\"values\":[\"count\"]}");

        assertThat(chart).isEqualTo("{\"chart\":{\"type\":\"pie\",\"title\":\"Theo khu\",\"label\":\"Khu\","
                + "\"values\":[\"count\"]},\"rows\":[{\"Khu\":\"A\",\"count\":2},{\"Khu\":\"B\",\"count\":2}]}");
        assertThat(TableData.parse(chart).orElseThrow().columns()).containsExactly("Khu", "count");
    }

    @Test
    void aChartTurnsNumbersInTextIntoNumbers() {
        assertThat(run("table.chart", SALES, "{\"type\":\"bar\",\"label\":\"Món\",\"values\":[\"Giá\",\"SL\"]}"))
                .contains("{\"Món\":\"Bún\",\"Giá\":30000.5,\"SL\":3}", "{\"Món\":\"Ấm trà\",\"Giá\":null,\"SL\":1}");
    }

    @Test
    void aFailureNamesTheColumnAndTheRow() {
        assertFails("table.compute", SALES, "{\"sort\":[{\"column\":\"Nope\"}]}", "table_column_missing",
                "No column named: Nope");
        assertFails("table.compute", SALES, "{\"aggregates\":[{\"fn\":\"sum\",\"column\":\"Món\"}]}",
                "table_not_a_number", "Not a number in row 1 of column: Món");
        assertFails("table.chart", SALES, "{\"type\":\"bar\",\"label\":\"Khu\",\"values\":[\"Món\"]}",
                "table_not_a_number", "row 1");
        assertFails("table.compute", "just text", "{}", "table_needs_table", "needs a table");
    }

    @Test
    void numbersPastTheSharedLengthRuleAreRefusedBeforeTheyAreWrittenOut() {
        assertFails("table.compute", "[{\"a\":1e999999999}]", "{}", "table_too_large", "digits");
        assertFails("table.compute", "[{\"a\":1e800},{\"a\":1e-800}]",
                "{\"aggregates\":[{\"fn\":\"sum\",\"column\":\"a\"}]}", "table_too_large", "digits");
    }

    @Test
    void aConfigThatCannotRunIsRefusedWhenItIsSaved() {
        assertThat(StepConfigRules.fault("table.compute",
                "{\"computed\":{\"name\":\"x\",\"expression\":\"1 +\"}}")).contains("computed.expression");
        assertThat(StepConfigRules.fault("table.compute", "{\"filters\":[{\"column\":\"a\",\"op\":\"gt\"}]}"))
                .contains("needs a value");
        assertThat(StepConfigRules.fault("table.compute", "{\"aggregates\":[{\"fn\":\"sum\"}]}"))
                .contains("needs a column");
        assertThat(StepConfigRules.fault("table.compute",
                "{\"groupBy\":[\"a\"],\"aggregates\":[{\"fn\":\"count\",\"as\":\"a\"}]}")).contains("same name");
        assertThat(StepConfigRules.fault("table.chart",
                "{\"type\":\"pie\",\"label\":\"a\",\"values\":[\"b\",\"c\"]}")).contains("one column");
        assertThat(StepConfigRules.fault("table.chart", "{\"type\":\"bar\",\"label\":\"a\",\"values\":[\"a\"]}"))
                .contains("named twice");
        assertThat(StepConfigRules.fault("table.compute", "{}")).isNull();
    }
}
