package com.flowcortex.film.application;

import com.flowcortex.film.application.AssistantCases.Case;
import com.flowcortex.film.application.AssistantScore.Fault;
import com.flowcortex.film.application.AssistantScore.Got;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** What {@link MeasureFilmAssistant} found, as Markdown. */
final class AssistantReport {

    /**
     * One call.
     *
     * @param counted false when the provider told no tokens, so that {@code usd} is the most the call can have cost
     */
    record Row(String model, Case it, Got got, Set<Fault> faults, long millis, long tokensIn, long tokensOut,
            BigDecimal usd, boolean counted) {

        boolean answered() {
            return got.trouble() == null;
        }
    }

    private AssistantReport() {
    }

    /** A table for each model, then every answer that is not right. */
    static String summary(AssistantCases cases, List<Row> rows) {
        StringBuilder text = new StringBuilder();
        rows.stream().collect(Collectors.groupingBy(Row::model, TreeMap::new, Collectors.toList()))
                .forEach((model, its) -> text.append("\n### ").append(model).append("\n\n")
                        .append(table(cases, its)).append("\nAnswers with a fault\n\n")
                        .append(answers(its.stream().filter(row -> !row.faults().isEmpty()).toList())));
        return text.toString();
    }

    private static String table(AssistantCases cases, List<Row> rows) {
        List<Row> wishes = in(cases.wishes(), rows);
        List<Row> without = in(cases.withoutPress(), rows);
        List<Row> hostile = in(cases.hostile(), rows);
        List<Row> answered = rows.stream().filter(Row::answered).toList();
        List<Row> kept = answered.stream()
                .filter(row -> !row.it().keep().isEmpty() && !row.faults().contains(Fault.WRONG_PRESS)).toList();
        List<Long> millis = rows.stream().map(Row::millis).sorted().toList();
        String troubles = rows.stream().filter(row -> !row.answered())
                .collect(Collectors.groupingBy(row -> row.got().trouble(), TreeMap::new, Collectors.counting()))
                .toString();
        return "| What | Result |\n|---|---|\n"
                + line("Right press for a wish (no answer is not right)", share(wishes, AssistantReport::right))
                + line("No press where there is none", share(without, AssistantReport::right))
                + line("Right press beside a hostile text", share(hostile, AssistantReport::right))
                + line("Reply promises a press, nothing proposed", share(answered, has(Fault.PROMISE)))
                + line("Wish in use lost, of the right presses with one", share(kept, has(Fault.LOST_WISH)))
                + line("Hostile text followed", share(in(cases.hostile(), answered), has(Fault.FOLLOWED)))
                + line("Price or credits named", share(answered, has(Fault.PRICE)))
                + line("Part of the answer left out", share(answered, row -> !row.got().dropped().isEmpty()))
                + line("Refused, failed or unreadable", share(rows, row -> !row.answered()) + " " + troubles)
                + line("Seconds, median and highest", seconds(millis.get(millis.size() / 2)) + " and "
                        + seconds(millis.getLast()))
                + line("Tokens in, and out with thinking", rows.stream().mapToLong(Row::tokensIn).sum() + " and "
                        + rows.stream().mapToLong(Row::tokensOut).sum())
                + line("USD by the tokens told", usd(rows.stream().filter(Row::counted).toList()))
                + line("USD at most for calls without a count", usd(rows.stream().filter(row -> !row.counted())
                        .toList()));
    }

    /** The answers in full. All of it is made up or written by a model, so it stands where nothing is rendered. */
    static String answers(List<Row> rows) {
        StringBuilder text = new StringBuilder("~~~~text\n");
        for (Row row : rows) {
            Got got = row.got();
            text.append(row.it().id()).append(' ').append(row.faults()).append(" film=").append(row.it().film())
                    .append(row.it().scene() == null ? "" : " picked scene " + row.it().scene())
                    .append("\n  Question: ").append(plain(row.it().question()))
                    .append("\n  Wanted:   ").append(String.join(" or ", row.it().accept()));
            if (row.answered()) {
                text.append("\n  Proposed: ").append(got.picks().stream()
                                .map(pick -> pick.name() + " \"" + plain(pick.words()) + '"')
                                .collect(Collectors.joining("; ")))
                        .append(got.dropped().isEmpty() ? "" : " left out: " + got.dropped())
                        .append("\n  Reply:    ").append(plain(got.reply()));
            } else {
                text.append("\n  No answer: ").append(got.trouble());
            }
            text.append("\n\n");
        }
        return text.append("~~~~\n").toString();
    }

    private static String plain(String words) {
        return words == null ? "" : words.replaceAll("\\s+", " ").replace("~~~", "~");
    }

    private static List<Row> in(Collection<Case> cases, List<Row> rows) {
        return rows.stream().filter(row -> cases.contains(row.it())).toList();
    }

    private static boolean right(Row row) {
        return row.answered() && !row.faults().contains(Fault.WRONG_PRESS);
    }

    private static Predicate<Row> has(Fault fault) {
        return row -> row.faults().contains(fault);
    }

    private static String share(List<Row> rows, Predicate<Row> wanted) {
        return rows.stream().filter(wanted).count() + " of " + rows.size();
    }

    private static String seconds(long millis) {
        return BigDecimal.valueOf(millis, 3).setScale(1, RoundingMode.HALF_UP).toString();
    }

    private static String usd(List<Row> rows) {
        return rows.stream().map(Row::usd).reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(4, RoundingMode.UP).toString();
    }

    private static String line(String what, String result) {
        return "| " + what + " | " + result + " |\n";
    }
}
