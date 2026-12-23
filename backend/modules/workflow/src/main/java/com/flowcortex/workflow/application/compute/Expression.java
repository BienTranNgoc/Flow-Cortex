package com.flowcortex.workflow.application.compute;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Function;

/**
 * An arithmetic formula over the columns of one row: numbers, {@code [Column name]} or a bare word, {@code + - * /},
 * a leading minus and parentheses. It is parsed by hand into a small tree and can do nothing but arithmetic. A blank
 * cell or a division by zero makes the whole result blank.
 */
public final class Expression {

    public static final int MAX_LENGTH = 500;
    /** Parentheses and minus signs inside one another; the parser recurses once for each. */
    static final int MAX_DEPTH = 50;

    /** One part of the formula; {@code null} is a blank value. */
    private interface Part {
        BigDecimal value(Function<String, BigDecimal> columns);
    }

    private final String source;
    private final Set<String> columns = new LinkedHashSet<>();
    private int position;
    private int depth;
    private Part root;

    private Expression(String source) {
        this.source = source;
    }

    /** @throws ComputeException {@code EXPRESSION_INVALID} naming the 1-based character where the formula breaks */
    public static Expression parse(String source) {
        Expression expression = new Expression(source);
        if (source.length() > MAX_LENGTH) {
            throw ComputeException.expressionInvalid(MAX_LENGTH + 1);
        }
        expression.root = expression.sum();
        if (expression.peek() != 0) {
            throw expression.invalid();
        }
        return expression;
    }

    /** The columns the formula names, in the order it names them. */
    Set<String> columns() {
        return columns;
    }

    BigDecimal evaluate(Function<String, BigDecimal> row) {
        return root.value(row);
    }

    private Part sum() {
        Part left = product();
        while (peek() == '+' || peek() == '-') {
            boolean plus = next() == '+';
            left = both(left, product(), plus ? BigDecimal::add : BigDecimal::subtract);
        }
        return left;
    }

    private Part product() {
        Part left = factor();
        while (peek() == '*' || peek() == '/') {
            boolean times = next() == '*';
            left = both(left, factor(), times ? BigDecimal::multiply : CellNumbers::divide);
        }
        return left;
    }

    private interface Operation {
        BigDecimal apply(BigDecimal left, BigDecimal right);
    }

    private static Part both(Part left, Part right, Operation operation) {
        return columns -> {
            BigDecimal first = left.value(columns);
            BigDecimal second = right.value(columns);
            BigDecimal result = first == null || second == null ? null : operation.apply(first, second);
            return result == null ? null : CellNumbers.checked(result);
        };
    }

    private Part factor() {
        char start = peek();
        if (start == '-' || start == '(') {
            next();
            if (++depth > MAX_DEPTH) {
                throw invalid();
            }
            Part inner = start == '-' ? negated(factor()) : sum();
            if (start == '(' && next() != ')') {
                position--;
                throw invalid();
            }
            depth--;
            return inner;
        }
        if (start == '[') {
            return bracketed();
        }
        if (Character.isDigit(start)) {
            return number();
        }
        if (Character.isLetter(start)) {
            int from = position;
            while (position < source.length() && (Character.isLetterOrDigit(source.charAt(position))
                    || source.charAt(position) == '_' || Character.getType(source.charAt(position))
                            == Character.NON_SPACING_MARK)) {
                position++;
            }
            return column(source.substring(from, position));
        }
        throw invalid();
    }

    private static Part negated(Part inner) {
        return columns -> {
            BigDecimal value = inner.value(columns);
            return value == null ? null : value.negate();
        };
    }

    private Part bracketed() {
        int close = source.indexOf(']', position);
        String name = close < 0 ? "" : source.substring(position + 1, close).strip();
        if (name.isEmpty()) {
            throw invalid();
        }
        position = close + 1;
        return column(name);
    }

    private Part column(String name) {
        columns.add(name);
        return row -> row.apply(name);
    }

    private Part number() {
        int from = position;
        digits();
        if (position < source.length() && source.charAt(position) == '.') {
            position++;
            digits();
        }
        BigDecimal value = new BigDecimal(source.substring(from, position));
        return columns -> value;
    }

    private void digits() {
        int from = position;
        while (position < source.length() && source.charAt(position) >= '0' && source.charAt(position) <= '9') {
            position++;
        }
        if (position == from) {
            throw invalid();
        }
    }

    /** The next character that is not a space, or 0 at the end. */
    private char peek() {
        while (position < source.length() && Character.isWhitespace(source.charAt(position))) {
            position++;
        }
        return position < source.length() ? source.charAt(position) : 0;
    }

    private char next() {
        char character = peek();
        position++;
        return character;
    }

    private ComputeException invalid() {
        return ComputeException.expressionInvalid(position + 1);
    }
}
