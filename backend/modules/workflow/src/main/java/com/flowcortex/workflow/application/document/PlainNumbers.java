package com.flowcortex.workflow.application.document;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;

/**
 * How long a number is in plain digits, judged on its unscaled digits and its scale and never by expanding it:
 * {@code 1e999999999} is tiny as text and a billion digits written out.
 */
public final class PlainNumbers {

    /** The most digits a stored value or a table cell may have in plain digits. */
    public static final int MAX_DIGITS = 900;

    private PlainNumbers() {
    }

    /** The plain digits of a decimal; 0 for any other node, which is never longer in plain digits than in JSON. */
    static long digits(JsonNode node) {
        return node.isBigDecimal() ? digits(node.decimalValue()) : 0;
    }

    /** Whether {@code number} passes {@link #MAX_DIGITS}. */
    public static boolean isLong(BigDecimal number) {
        return digits(number) > MAX_DIGITS;
    }

    private static long digits(BigDecimal number) {
        long precision = number.precision();
        long scale = number.scale();
        return Math.max(precision, Math.max(precision - scale, scale));
    }

    /** Whether {@code node}, or a value anywhere inside it, passes {@link #MAX_DIGITS}. */
    public static boolean holdsLong(JsonNode node) {
        if (digits(node) > MAX_DIGITS) {
            return true;
        }
        for (JsonNode child : node) {
            if (holdsLong(child)) {
                return true;
            }
        }
        return false;
    }
}
