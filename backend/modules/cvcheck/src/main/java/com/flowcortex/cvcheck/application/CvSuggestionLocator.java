package com.flowcortex.cvcheck.application;

import com.flowcortex.cvcheck.application.CvDocumentContent.CvItem;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSection;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvSuggestionPlace;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** Finds the quoted sentence of a suggestion in the CV's own text and says what is unsafe in the improved one. */
final class CvSuggestionLocator {

    static final int MAX_PLACES = 10;
    private static final int MAX_QUOTE_CHARS = 1_000;

    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}\\u200B\\uFEFF]+");
    private static final String SPACE_CLASS = "[\\s\\p{Z}\\u200B\\uFEFF]";
    private static final String SPACE_REGEX = SPACE_CLASS + "++";
    // A place stands alone: only opening punctuation back to white space, only closing punctuation on to it.
    private static final String BEFORE_QUOTE = "(?<=(?:^|" + SPACE_CLASS + ")[\\p{Ps}\\p{Pi}\"'¿¡]{0,10})";
    private static final String AFTER_QUOTE =
            "(?=[\\p{Pe}\\p{Pf}.,;:!?…\"']*+(?:" + SPACE_CLASS + "|$))";
    private static final Pattern LEADING_BULLET = Pattern.compile(
            "^\\s*(?:(?:[•●▪■◦○‣∙·➢►✓]|\\uF0B7|\\uF0A7)\\s*|[–—*-]\\s+)");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\[(EMAIL|PHONE|LINK)_REDACTED]");
    private static final Pattern ENDS_WITH_PLACEHOLDER = Pattern.compile(PLACEHOLDER.pattern() + "$");
    private static final Pattern BLANK = Pattern.compile("\\[[^\\[\\]\\n]*]");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)*");
    // Inside a quote's pattern the shared pattern's \G has another meaning; this lookbehind overrules it, so a quoted
    // address never starts inside a longer local part.
    private static final String EMAIL_REGEX = "(?<![A-Za-z0-9._%+-])" + CvValidityGate.EMAIL.pattern();

    private CvSuggestionLocator() {
    }

    /** A suggestion as stored at opening; {@code openedItemId} is where its original was found once. */
    record StoredSuggestion(String id, String section, String original, String improved, String reason,
            String openedItemId, boolean hasBlank, List<String> unsupportedNumbers) {
    }

    static List<StoredSuggestion> fromReport(JsonNode report, String cvText, List<CvSection> sections) {
        Set<String> cvNumbers = new LinkedHashSet<>();
        Matcher numbers = NUMBER.matcher(cvText);
        while (numbers.find()) {
            cvNumbers.add(digits(numbers.group()));
        }
        List<StoredSuggestion> out = new ArrayList<>();
        for (JsonNode bullet : report.path("rewrittenBullets")) {
            if (!bullet.isObject()) {
                continue;
            }
            String original = text(bullet, "original");
            String improved = text(bullet, "improved");
            List<CvSuggestionPlace> places = locate(original, sections);
            out.add(new StoredSuggestion("g" + (out.size() + 1), text(bullet, "section"), original, improved,
                    text(bullet, "reason"), places.size() == 1 ? places.getFirst().itemId() : null,
                    BLANK.matcher(improved).find(), unsupported(improved, cvNumbers)));
        }
        return out;
    }

    /** Up to {@link #MAX_PLACES} places; an original spread over two items is not one. */
    static List<CvSuggestionPlace> locate(String original, List<CvSection> sections) {
        Quote quote = original.length() > MAX_QUOTE_CHARS ? null : quote(original);
        if (quote == null) {
            return List.of();
        }
        List<CvSuggestionPlace> places = new ArrayList<>();
        for (CvSection section : sections) {
            for (CvItem item : section.items()) {
                Composed text = Composed.of(item.text());
                if (!quote.mayBeIn(text.text())) {
                    continue;
                }
                Matcher match = quote.pattern().matcher(text.text());
                while (match.find()) {
                    int start = text.startOf(match.start());
                    places.add(new CvSuggestionPlace(item.id(), start, text.endOf(match.end() - 1) - start));
                    if (places.size() == MAX_PLACES) {
                        return places;
                    }
                }
            }
        }
        return places;
    }

    private record Quote(Pattern pattern, List<String> literals) {

        boolean mayBeIn(String text) {
            return literals.stream().allMatch(text::contains);
        }
    }

    private static Quote quote(String original) {
        String nfc = LEADING_BULLET.matcher(Normalizer.normalize(original, Normalizer.Form.NFC)).replaceFirst("");
        List<String> tokens = Arrays.stream(SPACE.split(nfc)).filter(token -> !token.isEmpty()).toList();
        if (tokens.isEmpty()) {
            return null;
        }
        List<String> literals = new ArrayList<>();
        // A contact detail may be written against its label or separator, so that end of a quote asks for no space.
        StringBuilder regex = new StringBuilder(
                PLACEHOLDER.matcher(tokens.getFirst()).lookingAt() ? "" : BEFORE_QUOTE);
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (i > 0) {
                regex.append(SPACE_REGEX);
            }
            Matcher placeholder = PLACEHOLDER.matcher(token);
            int from = 0;
            while (placeholder.find()) {
                literal(token.substring(from, placeholder.start()), regex, literals);
                regex.append("(?>").append(contact(placeholder.group(1))).append(')');
                if ("EMAIL".equals(placeholder.group(1))) {
                    literals.add("@");
                }
                from = placeholder.end();
            }
            literal(token.substring(from), regex, literals);
        }
        if (!ENDS_WITH_PLACEHOLDER.matcher(tokens.getLast()).find()) {
            regex.append(AFTER_QUOTE);
        }
        return new Quote(Pattern.compile(regex.toString()), literals);
    }

    private static void literal(String text, StringBuilder regex, List<String> literals) {
        if (!text.isEmpty()) {
            regex.append(Pattern.quote(text));
            literals.add(text);
        }
    }

    private static String contact(String kind) {
        return switch (kind) {
            case "EMAIL" -> EMAIL_REGEX;
            case "PHONE" -> CvPiiMasker.PHONE.pattern();
            default -> "(?i:" + CvPiiMasker.LINK.pattern() + ")";
        };
    }

    /** An item text in composed form, with the way back to offsets of the text as it is stored. */
    private record Composed(String text, int[] starts, int[] ends) {

        static Composed of(String source) {
            if (Normalizer.isNormalized(source, Normalizer.Form.NFC)) {
                return new Composed(source, null, null);
            }
            StringBuilder out = new StringBuilder();
            List<int[]> spans = new ArrayList<>();
            int from = 0;
            while (from < source.length()) {
                int to = from + Character.charCount(source.codePointAt(from));
                while (to < source.length() && isMark(source.codePointAt(to))) {
                    to += Character.charCount(source.codePointAt(to));
                }
                String segment = Normalizer.normalize(source.substring(from, to), Normalizer.Form.NFC);
                for (int i = 0; i < segment.length(); i++) {
                    spans.add(new int[] {from, to});
                }
                out.append(segment);
                from = to;
            }
            return new Composed(out.toString(), spans.stream().mapToInt(span -> span[0]).toArray(),
                    spans.stream().mapToInt(span -> span[1]).toArray());
        }

        private static boolean isMark(int codePoint) {
            int type = Character.getType(codePoint);
            return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK;
        }

        int startOf(int index) {
            return starts == null ? index : starts[index];
        }

        int endOf(int index) {
            return ends == null ? index + 1 : ends[index];
        }
    }

    private static List<String> unsupported(String improved, Set<String> cvNumbers) {
        Set<String> out = new LinkedHashSet<>();
        Matcher number = NUMBER.matcher(improved);
        while (number.find()) {
            if (!cvNumbers.contains(digits(number.group()))) {
                out.add(number.group());
            }
        }
        return List.copyOf(out);
    }

    private static String digits(String number) {
        return number.replace(".", "").replace(",", "");
    }

    private static String text(JsonNode bullet, String field) {
        return CvDocumentContent.clean(bullet.path(field).asString(""));
    }
}
