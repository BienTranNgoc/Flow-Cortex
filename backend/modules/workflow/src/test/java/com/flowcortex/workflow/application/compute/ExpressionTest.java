package com.flowcortex.workflow.application.compute;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.workflow.application.compute.ComputeException.Fault;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ExpressionTest {

    private static final Map<String, BigDecimal> ROW = new HashMap<>(Map.of("Giá", new BigDecimal("45000.5"),
            "Số lượng", new BigDecimal("3"), "zero", BigDecimal.ZERO));

    @ParameterizedTest
    @CsvSource({"1 + 2 * 3, 7", "(1 + 2) * 3, 9", "10 - 4 - 3, 3", "20 / 4 / 5, 1", "-(2 - 5), 3", "--2, 2",
            "2 * -3, -6", "0.1 + 0.2, 0.3", "[Giá] * [Số lượng], 135001.5", "Giá * 2, 90001.0", "[ Giá ], 45000.5"})
    void arithmeticIsExactAndFollowsTheUsualOrder(String formula, BigDecimal expected) {
        assertThat(Expression.parse(formula).evaluate(ROW::get)).isEqualByComparingTo(expected);
    }

    @Test
    void aBlankCellOrADivisionByZeroMakesTheResultBlank() {
        assertThat(Expression.parse("[missing] + 1").evaluate(ROW::get)).isNull();
        assertThat(Expression.parse("1 / zero + 1").evaluate(ROW::get)).isNull();
        assertThat(Expression.parse("1 / 3").evaluate(ROW::get).precision()).isEqualTo(34);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            1 +              | 4
            1 2              | 3
            (1 + 2           | 7
            1 + )            | 5
            [Giá             | 1
            []               | 1
            1.               | 3
            2 ** 3           | 4
            Math.exp(1)      | 5
            a = 1            | 3
            "x"              | 1
            """)
    void anythingElseIsRefusedAtTheCharacterWhereItBreaks(String formula, int position) {
        assertThatThrownBy(() -> Expression.parse(formula)).isInstanceOfSatisfying(ComputeException.class, e -> {
            assertThat(e.fault()).isEqualTo(Fault.EXPRESSION_INVALID);
            assertThat(e).hasMessageEndingWith("at character " + position);
        });
    }

    @Test
    void depthAndLengthAreBounded() {
        assertThat(Expression.parse("(".repeat(50) + "1" + ")".repeat(50)).evaluate(ROW::get)).isEqualTo("1");
        assertThatThrownBy(() -> Expression.parse("(".repeat(51) + "1" + ")".repeat(51)))
                .isInstanceOf(ComputeException.class);
        assertThatThrownBy(() -> Expression.parse("-".repeat(400) + "1")).isInstanceOf(ComputeException.class);
        assertThatThrownBy(() -> Expression.parse("1" + "+1".repeat(250))).isInstanceOf(ComputeException.class);
    }

    @Test
    void aProductLongerThanTheSharedNumberRuleIsRefused() {
        Map<String, BigDecimal> row = Map.of("n", new BigDecimal("1e600"));

        assertThatThrownBy(() -> Expression.parse("n * n").evaluate(row::get)).isInstanceOfSatisfying(
                ComputeException.class, e -> assertThat(e.fault()).isEqualTo(Fault.TOO_LARGE));
    }
}
