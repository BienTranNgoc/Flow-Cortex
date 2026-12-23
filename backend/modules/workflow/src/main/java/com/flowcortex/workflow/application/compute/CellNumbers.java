package com.flowcortex.workflow.application.compute;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.flowcortex.workflow.application.document.PlainNumbers;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Optional;
import java.util.regex.Pattern;

/** Cells as exact decimals, every one of them within {@link PlainNumbers#MAX_DIGITS}. */
final class CellNumbers {

    /** A leading zero marks a code or a phone number, so such a text is not a number. */
    private static final Pattern PLAIN = Pattern.compile("-?(0|[1-9]\\d{0,29})(\\.\\d{1,30})?");
    private static final JsonNodeFactory EXACT = JsonNodeFactory.withExactBigDecimals(true);

    private CellNumbers() {
    }

    static boolean isBlank(JsonNode cell) {
        return cell.isNull() || cell.isTextual() && cell.textValue().isBlank();
    }

    /** The number in a cell, whether stored as one or as plain digits; empty for anything else. */
    static Optional<BigDecimal> read(JsonNode cell) {
        if (cell.isNumber()) {
            return Optional.of(checked(cell.decimalValue()));
        }
        return cell.isTextual() ? read(cell.textValue()) : Optional.empty();
    }

    static Optional<BigDecimal> read(String text) {
        String digits = text.strip();
        return PLAIN.matcher(digits).matches() ? Optional.of(new BigDecimal(digits)) : Optional.empty();
    }

    /** The number itself when it is short enough to be kept. */
    static BigDecimal checked(BigDecimal number) {
        if (PlainNumbers.isLong(number)) {
            throw ComputeException.tooLarge("A number of the table has more than " + PlainNumbers.MAX_DIGITS
                    + " digits.");
        }
        return number;
    }

    /** 34 digits, since a quotient such as 1/3 has no exact decimal; {@code null} when dividing by zero. */
    static BigDecimal divide(BigDecimal dividend, BigDecimal divisor) {
        return divisor.signum() == 0 ? null : checked(dividend.divide(divisor, MathContext.DECIMAL128));
    }

    /** The cell of a computed number, without the trailing zeros arithmetic leaves behind; blank for {@code null}. */
    static JsonNode cell(BigDecimal number) {
        if (number == null) {
            return EXACT.nullNode();
        }
        BigDecimal stripped = number.stripTrailingZeros();
        return EXACT.numberNode(stripped.scale() < 0 ? stripped.setScale(0) : stripped);
    }
}
