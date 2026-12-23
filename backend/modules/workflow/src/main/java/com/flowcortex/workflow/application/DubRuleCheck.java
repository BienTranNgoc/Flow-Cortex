package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.RunOptions;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which pairs may be remembered, and which of the AI's proposals may be suggested. Strict on purpose: a price,
 * number or name that got through would be said in a later video about something else.
 */
final class DubRuleCheck {

    enum Refusal {
        LENGTH,
        NOT_ALLOWED
    }

    /** A line the person changed in the review. */
    record Edit(int index, String zh, String draft, String approved) {
    }

    private static final int MAX_VI = 40;
    static final int IGNORE_CASE = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    static final String WORD_START = "(?<![\\p{L}\\p{N}])";
    static final String WORD_END = "(?![\\p{L}\\p{N}])";
    private static final Pattern PHRASE = Pattern.compile("\\p{IsHan}{2,12}");
    /** Control characters and broken surrogates too: the database refuses some of them. */
    private static final Pattern BLANKS = Pattern.compile("[\\p{Z}\\p{Cc}\\p{Cs}]+");
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern NOT_A_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern AMOUNT = Pattern.compile("[\\p{N}\\p{Sc}%％]|" + WORD_START
            + "(?:một|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười|mươi|trăm|nghìn|ngàn|triệu|tỷ|tỉ|rưỡi"
            + "|nửa|chục|đồng|tệ|đô|vnd|vnđ|thứ tư|chủ nhật"
            + "|giảm|sale|khuyến mãi|miễn phí|freeship|tặng)" + WORD_END, IGNORE_CASE);
    private static final Pattern SENTENCE_START = Pattern.compile("(?:^|[.!?…])[^\\p{L}\\p{N}]*$");

    private DubRuleCheck() {
    }

    /**
     * The pair as it is stored: outer blanks gone, the wording composed and starting in lower case. A single word
     * keeps its capital, which marks it as a name.
     */
    static WordingPair normalized(String zh, String vi) {
        String wording = plain(vi);
        return new WordingPair(zh.strip(), wording.contains(" ") ? lowerFirstLetter(wording) : wording);
    }

    /** Why {@code pair}, already {@link #normalized}, may not be remembered; {@code null} when it may. */
    static Refusal refusal(WordingPair pair) {
        String vi = pair.vi();
        if (!PHRASE.matcher(pair.zh()).matches() || vi.isEmpty() || vi.codePointCount(0, vi.length()) > MAX_VI) {
            return Refusal.LENGTH;
        }
        if (AMOUNT.matcher(vi).find() || hasUpperCase(vi)) {
            return Refusal.NOT_ALLOWED;
        }
        return LETTER.matcher(vi).find() ? null : Refusal.LENGTH;
    }

    /** Whether a {@link #normalized} pair really comes from {@code edit} and names nothing typed for the sale. */
    static boolean comesFrom(WordingPair pair, Edit edit, RunOptions.Sales sales) {
        return edit.zh().contains(pair.zh())
                && isWordingIn(plain(edit.approved()), pair.vi())
                && !words(edit.draft()).containsAll(words(pair.vi()))
                && (sales == null || !overlaps(pair.vi(), sales.product()) && !overlaps(pair.vi(), sales.offer()));
    }

    /** Whether {@code line} has {@code vi} as whole words, with a capital only where a sentence starts. */
    private static boolean isWordingIn(String line, String vi) {
        Matcher found = Pattern.compile(WORD_START + Pattern.quote(vi) + WORD_END, IGNORE_CASE).matcher(line);
        while (found.find()) {
            String written = lowerFirstLetter(found.group());
            if (!hasUpperCase(written) && (written.equals(found.group())
                    || SENTENCE_START.matcher(line.substring(0, found.start())).find())) {
                return true;
            }
        }
        return false;
    }

    private static boolean overlaps(String vi, String typed) {
        if (typed == null || typed.isBlank()) {
            return false;
        }
        String wording = vi.toLowerCase(Locale.ROOT);
        String entered = plain(typed).toLowerCase(Locale.ROOT);
        return entered.contains(wording) || wording.contains(entered) || sharesCapitalizedWord(vi, typed);
    }

    private static boolean sharesCapitalizedWord(String vi, String typed) {
        Set<String> wording = words(vi);
        return NOT_A_WORD.splitAsStream(plain(typed)).filter(DubRuleCheck::hasUpperCase)
                .anyMatch(name -> wording.contains(name.toLowerCase(Locale.ROOT)));
    }

    private static Set<String> words(String text) {
        Set<String> words = new HashSet<>(Arrays.asList(NOT_A_WORD.split(plain(text).toLowerCase(Locale.ROOT))));
        words.remove("");
        return words;
    }

    /** {@code text} composed, with each run of blanks as one space and none around it. */
    static String plain(String text) {
        return BLANKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).replaceAll(" ").strip();
    }

    private static String lowerFirstLetter(String text) {
        Matcher first = LETTER.matcher(text);
        return first.find()
                ? text.substring(0, first.start()) + first.group().toLowerCase(Locale.ROOT)
                        + text.substring(first.end())
                : text;
    }

    private static boolean hasUpperCase(String text) {
        return text.codePoints().anyMatch(Character::isUpperCase);
    }
}
