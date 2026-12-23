package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.RunOptions;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** How a selling line says money: the price's text, a line's length read aloud, and the amounts a line names. */
final class SalesText {

    /** A sum of money in a line; {@code vnd} is false for one in another currency. */
    record Amount(BigDecimal value, boolean vnd) {

        private static Amount of(BigDecimal value, boolean vnd) {
            return new Amount(value.stripTrailingZeros(), vnd);
        }
    }

    /** Digits grouped by thousands ({@code 1.250.000}), or plain digits with an optional decimal part. */
    private static final String NUMBER = "\\d{1,3}(?:[.,]\\d{3})+(?!\\d)|\\d+(?:[.,]\\d+)?";
    private static final Pattern NUMBERS = Pattern.compile(NUMBER);
    private static final Pattern GROUPED = Pattern.compile("\\d{1,3}(?:[.,]\\d{3})+");
    /** "đồng giá", "đồng hồ", "đồng bộ" and "đồng phục" are words of their own, not the currency. */
    private static final String DONG = "đồng(?!\\s+(?:giá|hồ|bộ|phục))|đ|₫|vnđ|vnd";
    private static final String THOUSAND = "nghìn|ngàn|k";
    private static final String UNIT = "nhân dân tệ|tệ|[¥￥$]|đô la|đô|usd|tỷ|tỉ|triệu|tr|" + THOUSAND + "|" + DONG;
    private static final String UNIT_END = "(?![\\p{L}\\p{N}])";
    /** What follows a number that counts or measures things, not money. */
    private static final String COUNTED = "(?!\\s*(?:người|khách|lượt|đơn|chiếc|cái|sản phẩm|suất|đánh giá|bình luận|"
            + "ml|lít|mah|g|gr|gam|kg|mm|cm|m|w)" + UNIT_END + ")";
    /** Looks back from behind the unit: "chỉ 299 nghìn chiếc này" is a price all the same. */
    private static final String AFTER_PRICE_WORD =
            "(?<=(?:giá|chỉ)[\\s:]{1,3}[\\d.,]{1,13}\\s{0,2}(?:" + UNIT + "))";
    private static final String PHRASE_END = "(?=\\s*(?:$|[,.!?;](?!\\d)))";
    /** Grouped digits that may be a price without a unit. */
    private static final String BARE = "[1-9]\\d{0,2}(?:[.,]\\d{3})+(?![.,]?\\d)";
    private static final String NO_UNIT = "(?!\\s*(?:(?:" + UNIT + ")" + UNIT_END + "|(?:tr|k)\\d))";
    private static final String PRICE_WORD = "(?<!\\p{L})(?:giá|chỉ|còn|với)(?:\\s+(?:là|từ|chỉ|còn))?[\\s:]+";
    /**
     * Without a unit, grouped digits are a price after a price word or where the phrase ends, and other digits only
     * after "giá" or "chỉ" with nothing counted behind them. A number with a unit is a price unless it counts
     * things ("10 nghìn chiếc") or is a picture size ("4K").
     */
    private static final Pattern AMOUNT = Pattern.compile("[¥￥$]\\s*(?<foreign>" + NUMBER + ")"
            + "|" + PRICE_WORD + "(?<priced>" + BARE + ")" + NO_UNIT + COUNTED
            + "|(?<!\\p{L})(?:giá|chỉ)(?:\\s+(?:là|từ|chỉ|còn))?[\\s:]+(?<short>" + NUMBER + ")"
            + "(?:" + PHRASE_END + "|(?=\\s+(?:thôi|nhé|nha|ạ|luôn|đó)" + UNIT_END + "))"
            + "|(?<![\\d.,])(?<last>" + BARE + ")" + PHRASE_END
            + "|(?<millions>\\d+)\\s*(?:triệu|tr)\\s+(?:(?<thousands>\\d{1,3})\\s*(?:" + THOUSAND + ")" + UNIT_END
            + "|(?<tenths>\\d{1,3})" + PHRASE_END + ")"
            + "|(?<kilos>\\d+)\\s*(?:" + THOUSAND + ")\\s+(?<ones>\\d{3})\\s*(?:" + DONG + ")" + UNIT_END
            + "|(?<![\\p{L}\\d.,])(?<!(?:giá|chỉ|còn)\\s)[248]K" + UNIT_END
            + "|(?<number>" + NUMBER + ")\\s*(?:(?<unit>" + UNIT + ")" + UNIT_END
            + "(?:" + AFTER_PRICE_WORD + "|" + COUNTED + ")(?<half>\\s+rưỡi)?"
            + "|(?<joined>tr|k)(?<rest>\\d+))", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** "99-199 nghìn": the unit belongs to both numbers. */
    private static final Pattern RANGE = Pattern.compile("(" + NUMBER + ")\\s*[-–—]\\s*(?=(?:" + NUMBER + ")\\s*("
            + UNIT + ")" + UNIT_END + ")", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Map<String, Integer> VND = Map.ofEntries(Map.entry("k", 1_000), Map.entry("nghìn", 1_000),
            Map.entry("ngàn", 1_000), Map.entry("triệu", 1_000_000), Map.entry("tr", 1_000_000),
            Map.entry("tỷ", 1_000_000_000), Map.entry("tỉ", 1_000_000_000), Map.entry("đồng", 1), Map.entry("đ", 1),
            Map.entry("₫", 1), Map.entry("vnđ", 1), Map.entry("vnd", 1));

    private static final String[] DIGITS =
            {"không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"};
    private static final String[] SCALES = {"", " nghìn", " triệu", " tỷ"};
    /** Longer digit runs (a phone number) are read digit by digit. */
    private static final int LONGEST_NUMBER = 12;

    private SalesText() {
    }

    /** {@code 199 nghìn}, {@code 2 triệu}, {@code 1 tỷ}, otherwise {@code 1.250.000 đồng}. */
    static String price(long vnd) {
        if (vnd % 1_000_000_000 == 0) {
            return vnd / 1_000_000_000 + " tỷ";
        }
        if (vnd % 1_000_000 == 0) {
            return vnd / 1_000_000 + " triệu";
        }
        if (vnd % 1_000 == 0 && vnd < 1_000_000) {
            return vnd / 1_000 + " nghìn";
        }
        return String.format(Locale.ROOT, "%,d", vnd).replace(',', '.') + " đồng";
    }

    /** The line's length with every number counted as the Vietnamese words it is read with. */
    static int spokenLength(String line) {
        return DubSegments.length(NUMBERS.matcher(line).replaceAll(number -> words(number.group())));
    }

    private static String words(String number) {
        if (GROUPED.matcher(number).matches()) {
            return whole(number.replaceAll("[.,]", ""));
        }
        String[] parts = number.split("[.,]");
        return parts.length == 1 ? whole(parts[0]) : whole(parts[0]) + " phẩy " + digitByDigit(parts[1]);
    }

    private static String whole(String digits) {
        if (digits.length() > LONGEST_NUMBER || digits.length() > 1 && digits.startsWith("0")) {
            return digitByDigit(digits);
        }
        long value = Long.parseLong(digits);
        if (value == 0) {
            return DIGITS[0];
        }
        List<String> groups = new ArrayList<>();
        for (int scale = SCALES.length - 1; scale >= 0; scale--) {
            int group = (int) (value / (long) Math.pow(1_000, scale) % 1_000);
            if (group > 0) {
                groups.add(group(group, !groups.isEmpty()) + SCALES[scale]);
            }
        }
        return String.join(" ", groups);
    }

    /** 1 to 999 in words; {@code follows} a larger group, a missing hundred is still read. */
    private static String group(int value, boolean follows) {
        int hundreds = value / 100;
        int tens = value / 10 % 10;
        int ones = value % 10;
        List<String> words = new ArrayList<>();
        if (hundreds > 0 || follows) {
            words.add(DIGITS[hundreds] + " trăm");
        }
        if (tens > 0) {
            words.add(tens == 1 ? "mười" : DIGITS[tens] + " mươi");
        } else if (ones > 0 && !words.isEmpty()) {
            words.add("linh");
        }
        if (ones == 1 && tens > 1) {
            words.add("mốt");
        } else if (ones == 5 && tens > 0) {
            words.add("lăm");
        } else if (ones > 0) {
            words.add(DIGITS[ones]);
        }
        return String.join(" ", words);
    }

    private static String digitByDigit(String digits) {
        return String.join(" ", digits.chars().mapToObj(digit -> DIGITS[digit - '0']).toList());
    }

    /** Every sum of money {@code line} writes in digits, in the order they are said. */
    static List<Amount> amounts(String line) {
        return AMOUNT.matcher(RANGE.matcher(plain(line)).replaceAll("$1 $2, ")).results()
                .map(SalesText::amount).filter(Objects::nonNull).toList();
    }

    /** One form for text that looks the same: composed letters and ordinary spaces. */
    private static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC).replaceAll("\\p{Z}+", " ");
    }

    /** Null for a picture size, which is matched only so that it is not read as thousands. */
    private static Amount amount(MatchResult match) {
        if (match.group("foreign") != null) {
            return Amount.of(value(match.group("foreign")), false);
        }
        for (String bare : new String[] {"priced", "short", "last"}) {
            if (match.group(bare) != null) {
                return Amount.of(value(match.group(bare)), true);
            }
        }
        if (match.group("millions") != null) {
            String thousands = match.group("thousands");
            return thousands == null ? fraction(match.group("millions"), match.group("tenths"), "triệu")
                    : Amount.of(new BigDecimal(match.group("millions")).movePointRight(3)
                            .add(new BigDecimal(thousands)).movePointRight(3), true);
        }
        if (match.group("kilos") != null) {
            return Amount.of(new BigDecimal(match.group("kilos")).movePointRight(3)
                    .add(new BigDecimal(match.group("ones"))), true);
        }
        if (match.group("number") == null) {
            return null;
        }
        if (match.group("rest") != null) {
            return fraction(match.group("number"), match.group("rest"), match.group("joined"));
        }
        BigDecimal number = value(match.group("number"));
        Integer unit = VND.get(match.group("unit").toLowerCase(Locale.ROOT));
        if (unit == null) {
            return Amount.of(number, false);
        }
        BigDecimal whole = match.group("half") == null ? number : number.add(new BigDecimal("0.5"));
        return Amount.of(whole.multiply(BigDecimal.valueOf(unit)), true);
    }

    /** "2tr5", "1 triệu 2", "59k9": the digits behind the unit are its decimals. */
    private static Amount fraction(String number, String decimals, String unit) {
        return Amount.of(value(number).add(new BigDecimal("0." + decimals))
                .multiply(BigDecimal.valueOf(VND.get(unit.toLowerCase(Locale.ROOT)))), true);
    }

    private static BigDecimal value(String number) {
        return new BigDecimal(GROUPED.matcher(number).matches() ? number.replaceAll("[.,]", "")
                : number.replace(',', '.'));
    }

    /**
     * Whether every amount in {@code line} is the entered price or one typed in the offer. An offer's grouped number
     * without a unit counts too, since the line may say it where it reads as a price. The product name allows no
     * amount: only the name itself, and its grouped numbers away from a price word or a unit, are not looked at.
     */
    static boolean onlyEnteredAmounts(RunOptions.Sales sales, String line) {
        Set<Amount> entered = new HashSet<>();
        if (sales.price() != null) {
            entered.add(vnd(sales.price()));
        }
        if (sales.offer() != null) {
            entered.addAll(amounts(sales.offer()));
            GROUPED.matcher(sales.offer()).results()
                    .forEach(number -> entered.add(Amount.of(value(number.group()), true)));
        }
        return amounts(withoutProduct(sales.product(), plain(line))).stream()
                .allMatch(amount -> amount.vnd() && entered.contains(amount));
    }

    private static String withoutProduct(String product, String line) {
        if (product == null) {
            return line;
        }
        int flags = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        String name = plain(product).strip();
        String rest = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(name) + UNIT_END, flags).matcher(line)
                .replaceAll("_");
        for (MatchResult number : GROUPED.matcher(name).results().toList()) {
            rest = Pattern.compile("(?<!(?:giá|chỉ|còn|với)[\\s:]{1,3})(?<![\\d.,])" + Pattern.quote(number.group())
                    + "(?![.,]?\\d)" + NO_UNIT, flags).matcher(rest).replaceAll("_");
        }
        return rest;
    }

    /** Whether a price was entered that none of {@code lines} says. */
    static boolean priceMissing(RunOptions.Sales sales, Iterable<String> lines) {
        if (sales.price() == null) {
            return false;
        }
        for (String line : lines) {
            if (line != null && amounts(line).contains(vnd(sales.price()))) {
                return false;
            }
        }
        return true;
    }

    private static Amount vnd(long value) {
        return Amount.of(BigDecimal.valueOf(value), true);
    }
}
