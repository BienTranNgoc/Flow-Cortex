package com.flowcortex.workflow.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;

/**
 * The checks of a {@code text.validate} step. Lengths count code points; a word matches whole words, ignoring case
 * and Unicode composition. The pattern is the author's own, so it runs on RE2, which never backtracks: its work grows
 * with the text times the pattern's size, both bounded here, and it stops after {@link #PATTERN_BUDGET_MS}.
 */
record TextCheck(int minLength, int maxLength, List<String> required, List<String> forbidden, Pattern pattern) {

    static final int MAX_LENGTH = 200_000;
    static final int MAX_WORDS = 50;
    static final int MAX_WORD_LENGTH = 100;
    static final int MAX_PATTERN_LENGTH = 500;
    static final long PATTERN_BUDGET_MS = 1_000;
    /** The most states a pattern may expand to: RE2 writes {@code x{n}} out as n copies before it runs. */
    static final int MAX_PATTERN_STATES = 10_000;

    /** The highest count RE2 accepts. */
    private static final int MAX_REPEAT = 1_000;
    private static final java.util.regex.Pattern REPEAT = java.util.regex.Pattern.compile("\\{(\\d+)(?:,(\\d*))?\\}");

    /** The pattern ran past its time or depth on this text. */
    static final class PatternTooSlowException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        PatternTooSlowException() {
            super("pattern too slow", null, false, false);
        }
    }

    static String fault(String configJson) {
        JsonNode config = WorkStepConfig.parse(configJson);
        String words = WorkStepConfig.textListFault(config, "required", MAX_WORD_LENGTH);
        if (words == null) {
            words = WorkStepConfig.textListFault(config, "forbidden", MAX_WORD_LENGTH);
        }
        if (words != null) {
            return words;
        }
        if (config.path("minLength").asInt(0) > config.path("maxLength").asInt(MAX_LENGTH)) {
            return "minLength must not be above maxLength";
        }
        String pattern = WorkStepConfig.text(config, "pattern");
        String patternFault = pattern == null ? null : patternFault(pattern);
        if (patternFault != null) {
            return patternFault;
        }
        boolean checksNothing = pattern == null && !config.has("minLength") && !config.has("maxLength")
                && config.path("required").isEmpty() && config.path("forbidden").isEmpty();
        return checksNothing ? "set at least one of minLength, maxLength, required, forbidden and pattern" : null;
    }

    private static String patternFault(String pattern) {
        // A longer one is the schema's to refuse, and is not worth compiling first.
        if (pattern.length() > MAX_PATTERN_LENGTH) {
            return null;
        }
        if (mayPassMaxStates(pattern)) {
            return "pattern repeats too much: use smaller numbers in {n,m}, or fewer of them inside each other";
        }
        try {
            Pattern.compile(pattern);
            return null;
        } catch (PatternSyntaxException e) {
            return "pattern is not a valid regular expression, or uses a part that is not supported: look-around, "
                    + "back-references, possessive repeats and atomic groups cannot be used";
        }
    }

    /**
     * Judged on the text, because compiling is what would exhaust the memory. Counts can multiply only when the
     * repeated item is a group, so when the count follows {@code )} (or the end of a quote, which may be empty and
     * leave the group before it as the item); every other count adds its copies once. The guess is never too low.
     */
    private static boolean mayPassMaxStates(String pattern) {
        long copies = pattern.length();
        long factor = 1;
        for (Matcher repeat = REPEAT.matcher(pattern); repeat.find();) {
            long times = Math.max(1, Math.max(count(repeat.group(1)), count(repeat.group(2))));
            char before = repeat.start() == 0 ? ' ' : pattern.charAt(repeat.start() - 1);
            if (before == ')' || before == 'E') {
                factor *= times;
            } else {
                copies += times;
            }
            if (copies * factor > MAX_PATTERN_STATES) {
                return true;
            }
        }
        return false;
    }

    private static int count(String digits) {
        if (digits == null || digits.isEmpty()) {
            return 0;
        }
        return digits.length() > 4 ? MAX_REPEAT : Math.min(MAX_REPEAT, Integer.parseInt(digits));
    }

    /** The checks of a config that {@link #fault} accepts. */
    static TextCheck from(JsonNode config) {
        String pattern = WorkStepConfig.text(config, "pattern");
        return new TextCheck(config.path("minLength").asInt(0), config.path("maxLength").asInt(MAX_LENGTH),
                WorkStepConfig.texts(config, "required"), WorkStepConfig.texts(config, "forbidden"),
                pattern == null ? null : Pattern.compile(pattern));
    }

    /**
     * One line per check the text fails, in the shape the run page translates; empty when it passes. A text over
     * {@link #MAX_LENGTH} always fails on its length and is not searched.
     * @throws PatternTooSlowException when the pattern does not finish in time
     */
    List<String> problems(String text, LongSupplier nanoTime) {
        List<String> problems = new ArrayList<>();
        int length = text.codePointCount(0, text.length());
        if (length < minLength) {
            problems.add("Too short: " + length + " of at least " + minLength + " characters.");
        }
        if (length > maxLength) {
            problems.add("Too long: " + length + " of at most " + maxLength + " characters.");
        }
        if (length > MAX_LENGTH) {
            return problems;
        }
        String folded = fold(text);
        List<String> missing = required.stream().filter(word -> !holdsWord(folded, fold(word))).toList();
        if (!missing.isEmpty()) {
            problems.add("Missing words: " + String.join(", ", missing) + ".");
        }
        List<String> found = forbidden.stream().filter(word -> holdsWord(folded, fold(word))).toList();
        if (!found.isEmpty()) {
            problems.add("Forbidden words: " + String.join(", ", found) + ".");
        }
        if (pattern != null && !matches(text, nanoTime)) {
            problems.add("Pattern not matched.");
        }
        return problems;
    }

    private boolean matches(String text, LongSupplier nanoTime) {
        try {
            return pattern.matcher(new TimedText(text, nanoTime, nanoTime.getAsLong() + PATTERN_BUDGET_MS * 1_000_000))
                    .find();
        } catch (StackOverflowError e) {
            // RE2 follows a chain of optional parts by recursion, one frame per state.
            throw new PatternTooSlowException();
        }
    }

    private static String fold(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).strip();
    }

    private static boolean holdsWord(String text, String word) {
        for (int at = text.indexOf(word); at >= 0; at = text.indexOf(word, at + 1)) {
            int end = at + word.length();
            boolean startsWord = at == 0 || !Character.isLetterOrDigit(text.codePointBefore(at))
                    || !Character.isLetterOrDigit(word.codePointAt(0));
            boolean endsWord = end == text.length() || !Character.isLetterOrDigit(text.codePointAt(end))
                    || !Character.isLetterOrDigit(word.codePointBefore(word.length()));
            if (startsWord && endsWord) {
                return true;
            }
        }
        return false;
    }

    /** RE2 reads each character a few times and does bounded work between two reads, so a clock here always holds. */
    private record TimedText(CharSequence text, LongSupplier nanoTime, long deadline) implements CharSequence {

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(int index) {
            if (nanoTime.getAsLong() - deadline > 0) {
                throw new PatternTooSlowException();
            }
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new TimedText(text.subSequence(start, end), nanoTime, deadline);
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }
}
