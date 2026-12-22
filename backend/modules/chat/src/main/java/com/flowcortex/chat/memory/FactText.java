package com.flowcortex.chat.memory;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Text rules for what the model may store: one flat line without delimiters, a bounded key, and no contact
 * details. Pure.
 */
final class FactText {

    private static final Pattern KEY = Pattern.compile("[a-z0-9][a-z0-9_.-]{0,63}");
    private static final Pattern EMAIL = Pattern.compile("\\S+@\\S+\\.\\S+");
    private static final int PHONE_OR_CARD_DIGITS = 9;

    private FactText() {
    }

    /**
     * One line of at most {@code cap} code points: delimiters removed, every run of whitespace, invisible or
     * control characters one space, trimmed. Null reads as empty.
     */
    static String sanitize(String raw, int cap) {
        if (raw == null) {
            return "";
        }
        String flat = flatten(stripDelimiters(raw));
        if (flat.codePointCount(0, flat.length()) > cap) {
            flat = flat.substring(0, flat.offsetByCodePoints(0, cap)).stripTrailing();
        }
        return flat;
    }

    /** The key trimmed and lower-cased, or empty when it is not {@code [a-z0-9][a-z0-9_.-]{0,63}}. */
    static Optional<String> key(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String key = raw.strip().toLowerCase(Locale.ROOT);
        return KEY.matcher(key).matches() ? Optional.of(key) : Optional.empty();
    }

    /**
     * An email address, or a run of 9 or more digits once spaces, dots, dashes, brackets and a plus are
     * ignored: phone, card, bank and ID numbers. A ratio such as 9:16 or a date has fewer.
     */
    static boolean looksLikeContact(String value) {
        if (value == null) {
            return false;
        }
        if (EMAIL.matcher(value).find()) {
            return true;
        }
        int run = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                run++;
                if (run >= PHONE_OR_CARD_DIGITS) {
                    return true;
                }
            } else if (!isIgnoredBetweenDigits(c)) {
                run = 0;
            }
        }
        return false;
    }

    /** Removes {@code <<<} and {@code >>>} until none is left, so a neighbour pair cannot rebuild one. */
    static String stripDelimiters(String text) {
        String current = text;
        while (current.contains("<<<") || current.contains(">>>")) {
            current = current.replace("<<<", "").replace(">>>", "");
        }
        return current;
    }

    private static boolean isIgnoredBetweenDigits(char c) {
        return c == '.' || c == '-' || c == '(' || c == ')' || c == '[' || c == ']' || c == '+'
                || Character.isSpaceChar(c) || Character.isWhitespace(c);
    }

    private static String flatten(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean gap = false;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (isBlankLike(cp)) {
                gap = true;
                continue;
            }
            if (gap && !out.isEmpty()) {
                out.append(' ');
            }
            gap = false;
            out.appendCodePoint(cp);
        }
        return out.toString();
    }

    private static boolean isBlankLike(int cp) {
        if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
            return true;
        }
        int type = Character.getType(cp);
        return type == Character.CONTROL || type == Character.FORMAT || type == Character.LINE_SEPARATOR
                || type == Character.PARAGRAPH_SEPARATOR;
    }
}
