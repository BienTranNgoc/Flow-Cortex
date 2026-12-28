package com.flowcortex.film.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Whether the sound of a line says its written words, worked out from what a recogniser heard in it. It sees words
 * too many or missing, not a wrong single word or tone: a small recogniser confuses those itself.
 *
 * @param added   words heard that are not written
 * @param leftOut written words that were not heard
 */
public record LineCheck(State state, int added, int leftOut) {

    /** {@code HEARING} until the sound was heard; {@code UNKNOWN} when it could not be, or not well enough to judge. */
    public enum State {
        HEARING, GOOD, BAD, UNKNOWN
    }

    /** The language a film's lines are read and heard in. */
    public enum Language {
        VI("vi", " phần trăm ",
                "không một mốt hai ba bốn tư năm lăm nhăm sáu bảy bẩy tám chín mười mươi trăm nghìn ngàn triệu tỷ tỉ",
                "phẩy chấm linh lẻ", "rưỡi"),
        EN("en", " percent ", "zero one two three four five six seven eight nine ten eleven twelve thirteen "
                + "fourteen fifteen sixteen seventeen eighteen nineteen twenty thirty forty fifty sixty seventy "
                + "eighty ninety hundred thousand million billion first second third fourth fifth sixth seventh "
                + "eighth ninth tenth eleventh twelfth twentieth thirtieth",
                "and point", "st nd rd th");

        private static final Pattern VIETNAMESE = Pattern.compile("[ăâđêôơưĂÂĐÊÔƠƯ\\u1EA0-\\u1EF9]");

        private final String code;
        private final String percent;
        private final Set<String> numbers;
        /** Part of a number only between two number words. */
        private final Set<String> joiners;
        /** Part of a number also at its end. */
        private final Set<String> endings;

        Language(String code, String percent, String numbers, String joiners, String endings) {
            this.code = code;
            this.percent = percent;
            this.numbers = Set.of(numbers.split(" "));
            this.joiners = Set.of(joiners.split(" "));
            this.endings = Set.of(endings.split(" "));
        }

        /** Vietnamese as soon as one of the lines has a letter only Vietnamese has. */
        public static Language of(Collection<String> lines) {
            return lines.stream().anyMatch(line -> VIETNAMESE.matcher(composed(line)).find()) ? VI : EN;
        }

        public String code() {
            return code;
        }
    }

    /** A whole number, however many digits or words it was written with. */
    private static final String NUMBER = "#";
    /** A stretch whose letters without accents agree this much is the same words in another spelling. */
    private static final double ALIKE = 0.6;
    private static final int MOST_DIFFERENCES = 1;
    private static final int SHORT_LINE_WORDS = 2;

    private static final Pattern APOSTROPHE =
            Pattern.compile("(?<=[\\p{L}\\p{N}])['\\u2019](?=[\\p{L}\\p{N}])");
    private static final Pattern PIECE = Pattern.compile("\\p{Nd}+|[\\p{L}\\p{N}&&[^\\p{Nd}]]+");
    private static final Pattern ACCENT = Pattern.compile("\\p{M}+");

    /** A run of {@code size} equal entries, at {@code a} in the one list and at {@code b} in the other. */
    private record Block(int a, int b, int size) {
    }

    public static LineCheck of(String written, String heard, Language language) {
        List<String> said = new ArrayList<>();
        List<String> got = new ArrayList<>();
        match(words(written, language), words(heard, language), language, said, got);
        int added = 0;
        int leftOut = 0;
        int found = 0;
        int a = 0;
        int b = 0;
        for (Block block : equalRuns(said, got)) {
            List<String> missing = said.subList(a, block.a());
            List<String> extra = got.subList(b, block.b());
            if (alike(missing, extra)) {
                found += missing.size();
            } else {
                added += Math.max(extra.size() - missing.size(), 0);
                leftOut += Math.max(missing.size() - extra.size(), 0);
            }
            found += block.size();
            a = block.a() + block.size();
            b = block.b() + block.size();
        }
        boolean differs = added > 0 || leftOut > 0 || found < said.size();
        State state;
        if (said.isEmpty() || got.isEmpty() || found * 2 < said.size()
                || said.size() <= SHORT_LINE_WORDS && differs) {
            state = State.UNKNOWN;
        } else {
            state = added + leftOut > MOST_DIFFERENCES ? State.BAD : State.GOOD;
        }
        return new LineCheck(state, added, leftOut);
    }

    /**
     * Copies both lists to {@code said} and {@code got}. Where they differ and one side has a number in digits, the
     * number words of the other side become one mark as well.
     */
    private static void match(List<String> written, List<String> heard, Language language, List<String> said,
            List<String> got) {
        int a = 0;
        int b = 0;
        for (Block block : equalRuns(written, heard)) {
            List<String> left = written.subList(a, block.a());
            List<String> right = heard.subList(b, block.b());
            boolean digits = left.contains(NUMBER) || right.contains(NUMBER);
            said.addAll(numbers(left, language, digits));
            got.addAll(numbers(right, language, digits));
            a = block.a() + block.size();
            b = block.b() + block.size();
            said.addAll(written.subList(block.a(), a));
            got.addAll(heard.subList(block.b(), b));
        }
    }

    /** The compared words of a text: without signs and case, a number with a digit in it as one mark. */
    private static List<String> words(String text, Language language) {
        String plain = composed(text).toLowerCase(Locale.ROOT).replace("%", language.percent);
        List<String> pieces = PIECE.matcher(APOSTROPHE.matcher(plain).replaceAll("")).results()
                .map(MatchResult::group).toList();
        return numbers(pieces, language, false);
    }

    /**
     * The words with each number as one mark: {@code every} number, or only one with a digit in it. Number words are
     * everyday words too ("không", "ba", "năm"), so between two texts without digits they are compared as words.
     */
    private static List<String> numbers(List<String> pieces, Language language, boolean every) {
        List<String> words = new ArrayList<>();
        int at = 0;
        while (at < pieces.size()) {
            int end = at;
            while (number(pieces, end, language) || end > at && end < pieces.size()
                    && (language.endings.contains(pieces.get(end))
                            || language.joiners.contains(pieces.get(end)) && number(pieces, end + 1, language))) {
                end++;
            }
            if (end > at && (every || pieces.subList(at, end).stream().anyMatch(LineCheck::digits))) {
                words.add(NUMBER);
            } else {
                end = Math.max(end, at + 1);
                words.addAll(pieces.subList(at, end));
            }
            at = end;
        }
        return words;
    }

    private static boolean number(List<String> pieces, int at, Language language) {
        return at < pieces.size() && (digits(pieces.get(at)) || pieces.get(at).equals(NUMBER)
                || language.numbers.contains(pieces.get(at)));
    }

    private static boolean digits(String piece) {
        return Character.isDigit(piece.codePointAt(0));
    }

    /** The equal runs of both lists in order, and an empty one at their ends for what follows the last. */
    private static List<Block> equalRuns(List<String> said, List<String> got) {
        List<Block> equal = new ArrayList<>();
        align(said, 0, said.size(), got, 0, got.size(), equal);
        equal.add(new Block(said.size(), got.size(), 0));
        return equal;
    }

    /** The longest equal run, the first of several, then the same on both sides of it. */
    private static <T> void align(List<T> a, int aFrom, int aTo, List<T> b, int bFrom, int bTo, List<Block> found) {
        Block longest = new Block(aFrom, bFrom, 0);
        int[] runs = new int[bTo - bFrom + 1];
        for (int i = aFrom; i < aTo; i++) {
            int[] next = new int[runs.length];
            for (int j = bFrom; j < bTo; j++) {
                if (a.get(i).equals(b.get(j))) {
                    int size = runs[j - bFrom] + 1;
                    next[j - bFrom + 1] = size;
                    if (size > longest.size()) {
                        longest = new Block(i - size + 1, j - size + 1, size);
                    }
                }
            }
            runs = next;
        }
        if (longest.size() > 0) {
            align(a, aFrom, longest.a(), b, bFrom, longest.b(), found);
            found.add(longest);
            align(a, longest.a() + longest.size(), aTo, b, longest.b() + longest.size(), bTo, found);
        }
    }

    private static boolean alike(List<String> missing, List<String> extra) {
        if (missing.isEmpty() || extra.isEmpty()) {
            return false;
        }
        List<Integer> a = letters(missing);
        List<Integer> b = letters(extra);
        List<Block> equal = new ArrayList<>();
        align(a, 0, a.size(), b, 0, b.size(), equal);
        return 2.0 * equal.stream().mapToInt(Block::size).sum() / (a.size() + b.size()) >= ALIKE;
    }

    /** The letters of a stretch, joined, without accents. */
    private static List<Integer> letters(List<String> stretch) {
        String open = Normalizer.normalize(String.join("", stretch), Normalizer.Form.NFD);
        return ACCENT.matcher(open).replaceAll("").replace('đ', 'd').codePoints().boxed().toList();
    }

    private static String composed(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }
}
