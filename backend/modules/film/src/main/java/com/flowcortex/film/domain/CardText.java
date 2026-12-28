package com.flowcortex.film.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The words of a card as the film will show them, judged before anything is drawn: the join, which comes after the
 * member paid for the clips, fails for good on words it cannot write.
 *
 * @param broken the broken rules, none of them with a part of the words; empty when the text may be used
 */
public record CardText(String text, List<String> broken) {

    /** The same characters as the white space of the worker's language. */
    private static final Pattern SPACES = Pattern.compile("[\\t-\\r\\x1C-\\x1F\\x85\\p{Z}]+");
    private static final Pattern NOT_SHOWN = Pattern.compile("[{}\\\\\\p{C}\\x{FE00}-\\x{FE0F}\\x{20E3}]"
            + "|[\\p{So}\\p{Sk}&&[\\x{2190}-\\x{10FFFF}]]");
    /** Also one that a model wrote out as signs: without its backslash it would join two words with a letter. */
    private static final Pattern LINE_BREAK = Pattern.compile("\\R|\\\\[nrN]");

    /** Judges what a script model answered or a member typed. */
    public static CardText of(String typed) {
        String text = shown(typed);
        List<String> broken = new ArrayList<>();
        if (LINE_BREAK.matcher(typed.strip()).find()) {
            broken.add("its cardText is one line, without a line break.");
        }
        if (text.codePoints().noneMatch(Character::isLetterOrDigit)) {
            broken.add("its cardText holds at least one word.");
        }
        if (text.codePointCount(0, text.length()) > ScriptRules.MAX_CARD_TEXT) {
            broken.add("its cardText has 1 to " + ScriptRules.MAX_CARD_TEXT + " characters.");
        }
        if (!ScriptRules.CARD_CHARACTERS.matcher(text).matches()) {
            broken.add("its cardText holds only Vietnamese or English letters, digits and plain punctuation such as "
                    + ". , : ; ! ? - “ ” …");
        }
        return new CardText(text, List.copyOf(broken));
    }

    /** {@code clean_text} of the worker's {@code captions/card.py}: change both together. */
    private static String shown(String typed) {
        String line = SPACES.matcher(Normalizer.normalize(typed, Normalizer.Form.NFC)).replaceAll(" ");
        return SPACES.matcher(NOT_SHOWN.matcher(line).replaceAll("")).replaceAll(" ").strip();
    }
}
