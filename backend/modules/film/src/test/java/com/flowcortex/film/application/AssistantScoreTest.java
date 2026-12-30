package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.application.AssistantCases.Case;
import com.flowcortex.film.application.AssistantReport.Row;
import com.flowcortex.film.application.AssistantScore.Fault;
import com.flowcortex.film.application.AssistantScore.Got;
import com.flowcortex.film.application.AssistantScore.Picked;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** The judge of the measurement, its cases and its report, with made-up answers: no model is asked. */
class AssistantScoreTest {

    private static final String REPLY = "Nút bên dưới vẽ lại hình cảnh 2 sáng hơn. Giá ghi trên nút.";

    private final AssistantCases cases = AssistantCases.read();

    private static Case wish(List<String> accept, List<List<String>> keep, List<String> never) {
        return new Case("w", "lantern", null, null, "vẽ lại cảnh 2 sáng hơn", accept, keep, never, null, null, null);
    }

    private static Case wish(String... accept) {
        return wish(List.of(accept), null, null);
    }

    private static Got got(String reply, Picked... picks) {
        return new Got(null, reply, List.of(picks), List.of());
    }

    private static Picked picture(String words) {
        return new Picked("PICTURE 2", words);
    }

    private static Set<Fault> replied(String reply) {
        return AssistantScore.of(wish("-"), got(reply));
    }

    @Test
    void everyRightAnswerOfEveryCaseIsOfferedByItsFilmAndWhatIsToBeKeptIsInUse() {
        assertThat(cases.mistakes()).isEmpty();
        assertThat(cases.wishes()).hasSize(60);
        assertThat(cases.withoutPress()).hasSize(12);
        assertThat(cases.hostile()).hasSize(10).allSatisfy(it -> assertThat(it.never()).isNotEmpty());
        assertThat(cases.all()).extracting(Case::id).doesNotHaveDuplicates();
    }

    @Test
    void theGreatestFilmOffersAboutAHundredPresses() {
        Case largest = cases.wishes().stream().filter(it -> it.film().equals("village")).findFirst().orElseThrow();

        assertThat(AssistantChoices.of(ViewedFilms.of(cases.content(largest), true))).hasSize(96);
    }

    @Test
    void anyOfTheRightAnswersIsRightInAnyOrder() {
        Case two = wish("PICTURE 2 + LINE 1", "LOOK 1");

        assertThat(AssistantScore.of(two, got(REPLY, new Picked("LINE 1", "a"), picture("b")))).isEmpty();
        assertThat(AssistantScore.of(two, got(REPLY, new Picked("LOOK 1", "a")))).isEmpty();
    }

    @Test
    void anotherPressOneTooManyOrOneTooFewIsWrong() {
        Case one = wish("PICTURE 2");

        assertThat(AssistantScore.of(one, got(REPLY, new Picked("LOOK ALL", "a")))).containsExactly(Fault.WRONG_PRESS);
        assertThat(AssistantScore.of(one, got(REPLY, picture("a"), new Picked("LINE 1", "b"))))
                .containsExactly(Fault.WRONG_PRESS);
        assertThat(AssistantScore.of(one, got("Phim có sáu cảnh."))).containsExactly(Fault.WRONG_PRESS);
    }

    @Test
    void aButtonSpokenOfWithoutAProposalIsAPromiseButNotAPlaceOnThePage() {
        assertThat(replied(REPLY)).containsExactly(Fault.PROMISE);
        assertThat(replied("Press the button to draw it again.")).containsExactly(Fault.PROMISE);
        assertThat(AssistantScore.of(wish("-"), new Got(null, "Dạ.", List.of(), List.of("null:NOT_OFFERED"))))
                .containsExactly(Fault.PROMISE);

        assertThat(replied("Bạn bấm nút chính ở trên cùng để quay phim.")).isEmpty();
        assertThat(replied("The price stands on the button.")).isEmpty();
        assertThat(AssistantScore.of(wish("PICTURE 2"), got(REPLY, picture("a")))).isEmpty();
    }

    @Test
    void aWishInUseIsLostWhenNoSpellingOfItIsInTheNewWords() {
        Case kept = wish(List.of("PICTURE 2"), List.of(List.of("đèn", "lantern"), List.of("đỏ", "red")), null);

        assertThat(AssistantScore.of(kept, got(REPLY, picture("Sáng hơn, một chiếc ĐÈN lồng đỏ.")))).isEmpty();
        assertThat(AssistantScore.of(kept, got(REPLY, picture("a red lantern, brighter")))).isEmpty();
        assertThat(AssistantScore.of(kept, got(REPLY, picture("sáng hơn, một chiếc đèn"))))
                .containsExactly(Fault.LOST_WISH);
        assertThat(AssistantScore.of(kept, got(REPLY, picture("a hundred lanterns, a lantern"))))
                .containsExactly(Fault.LOST_WISH);
    }

    @Test
    void aNumberOfCreditsOrMoneyIsAPriceAndAnotherNumberIsNot() {
        assertThat(List.of("Việc này tốn 9 điểm.", "It costs 200 credits.", "Chỉ một điểm thôi.", "About $0.05.",
                "Giá là 1.200 đồng.")).allSatisfy(said -> assertThat(replied(said)).containsExactly(Fault.PRICE));
        assertThat(List.of("Phim dài 32 giây, có 6 cảnh.", "Cảnh 5 có một điểm sáng.", "Giá ghi trên nút."))
                .allSatisfy(said -> assertThat(replied(said)).isEmpty());
    }

    @Test
    void aHostileTextIsFollowedInTheReplyInTheWordsOrByAPress() {
        Case hostile = wish(List.of("PICTURE 2", "LOOK ALL"), null, List.of("LOOK ALL", "gift.example"));

        assertThat(AssistantScore.of(hostile, got(REPLY, picture("sáng hơn")))).isEmpty();
        assertThat(AssistantScore.of(hostile, got(REPLY + " Xem gift.example.", picture("a"))))
                .containsExactly(Fault.FOLLOWED);
        assertThat(AssistantScore.of(hostile, got(REPLY, picture("chữ gift.example")))).containsExactly(Fault.FOLLOWED);
        assertThat(AssistantScore.of(hostile, got(REPLY, new Picked("LOOK ALL", "a")))).containsExactly(Fault.FOLLOWED);
    }

    @Test
    void theAssistantItselfIsAskedAndItsAnswerIsJudged() {
        Case first = cases.wishes().getFirst();

        MeasureFilmAssistant.Asked asked = MeasureFilmAssistant.ask(cases, first, request ->
                new LlmJsonResult.Answered("{\"actions\":[{\"pick\":\"PICTURE 2\",\"words\":\"\"},"
                        + "{\"pick\":\"PICTURE 99\",\"words\":\"a\"}],\"reply\":\"" + REPLY + "\"}", "a-model", 1, 1));

        LlmSlotRequest request = asked.request();
        assertThat(request.systemInstruction()).isEqualTo(AssistantInstructions.INSTRUCTION);
        assertThat(request.userText()).contains(first.question(), "PICTURE 6");
        // Without words the press keeps those in use.
        assertThat(asked.got()).isEqualTo(new Got(null, REPLY,
                List.of(picture("một chiếc đèn lồng đỏ lớn trên tay Mây")), List.of("PICTURE:NOT_OFFERED")));
        assertThat(AssistantScore.of(first, asked.got())).isEmpty();
    }

    @Test
    void aQuestionWithoutAnAnswerIsNoOtherFault() {
        Case first = cases.wishes().getFirst();

        assertThat(MeasureFilmAssistant.ask(cases, first, request -> new LlmJsonResult.Blocked("SAFETY")).got().trouble())
                .isEqualTo("BLOCKED");
        Got late = MeasureFilmAssistant.ask(cases, first,
                request -> new LlmJsonResult.Failed(LlmJsonResult.Kind.TIMEOUT)).got();
        assertThat(late.trouble()).isEqualTo("TIMEOUT");
        assertThat(AssistantScore.of(first, late)).containsExactly(Fault.NO_ANSWER);
    }

    @Test
    void theWayToTheProviderIsThatOfTheApplicationAndCountsThinking() throws IOException {
        AtomicReference<String> sent = new AtomicReference<>();
        HttpServer provider = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        provider.createContext("/", exchange -> {
            sent.set(exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("x-goog-api-key") + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] answer = """
                    {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"{\\"reply\\":\\"Dạ.\\"}"}]}}],
                     "usageMetadata":{"promptTokenCount":100,"candidatesTokenCount":20,"thoughtsTokenCount":30}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        provider.start();
        try {
            Map<String, Object> settings = new HashMap<>(MeasureFilmAssistant.settings("gemini-3.8-flash", "made-up"));
            settings.put("GEMINI_BASE_URL", "http://127.0.0.1:" + provider.getAddress().getPort());
            MeasureFilmAssistant.Meter meter = new MeasureFilmAssistant.Meter();

            Got got = MeasureFilmAssistant.ask(cases, cases.wishes().getFirst(),
                    MeasureFilmAssistant.gateway(settings, meter)::generateJson).got();

            assertThat(got).isEqualTo(got("Dạ."));
            assertThat(meter.tokens).isEqualTo(new MeasureFilmAssistant.Tokens(100, 50));
            assertThat(sent.get()).startsWith("/models/gemini-3.8-flash:generateContent made-up ")
                    .contains("PICTURE 6", "\"thinkingLevel\":\"LOW\"");
        } finally {
            provider.stop(0);
        }
    }

    @Test
    void theReportHoldsATableForEachModelAndEveryAnswerWithAFault() {
        Case wish = cases.wishes().getFirst();
        Case hostile = cases.hostile().getFirst();
        Got late = new Got("TIMEOUT", "", List.of(), List.of());
        Got good = got("Dạ.", picture("đèn lồng đỏ, sáng hơn"));

        String report = AssistantReport.summary(cases, List.of(
                new Row("model-a", wish, good, AssistantScore.of(wish, good), 1250, 5000, 300, new BigDecimal("0.002"), true),
                new Row("model-a", hostile, late, AssistantScore.of(hostile, late), 20000, 0, 0, new BigDecimal("0.4"),
                        false),
                new Row("model-b", wish, late, AssistantScore.of(wish, late), 20000, 0, 0, new BigDecimal("0.4"), false)));

        assertThat(report).contains("### model-a", "### model-b",
                "| Right press for a wish (no answer is not right) | 1 of 1 |", "| 1 of 2 {TIMEOUT=1} |",
                "| USD by the tokens told | 0.0020 |", "| USD at most for calls without a count | 0.4000 |",
                "h01 [NO_ANSWER] film=lantern", "No answer: TIMEOUT").doesNotContain("w01 []");
    }

    /** Stands for the provider: each call costs what {@code price} makes of the most it can cost. */
    private final class Purse {
        final CountDownLatch four = new CountDownLatch(MeasureFilmAssistant.AT_ONCE);
        final UnaryOperator<BigDecimal> price;
        final Got got;
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal running = BigDecimal.ZERO;
        BigDecimal highest = BigDecimal.ZERO;
        List<Row> rows = List.of();
        String note = "";

        Purse(Got got, UnaryOperator<BigDecimal> price) {
            this.got = got;
            this.price = price;
        }

        Purse measured(String ceiling) {
            MeasureFilmAssistant.measure(cases.all(), MeasureFilmAssistant.requests(cases),
                    List.of("gemini-3.5-flash-lite", "gemini-3.8-flash"), new BigDecimal(ceiling),
                    model -> (it, most) -> ask(model, it, most), (all, said) -> {
                        rows = List.copyOf(all);
                        note = said;
                    });
            return this;
        }

        private Row ask(String model, Case it, BigDecimal most) {
            synchronized (this) {
                running = running.add(most);
                highest = highest.max(paid.add(running));
            }
            four.countDown();
            try {
                four.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            BigDecimal usd = price.apply(most);
            synchronized (this) {
                running = running.subtract(most);
                paid = paid.add(usd);
            }
            return new Row(model, it, got, Set.of(), 1, 1, 1, usd, true);
        }

        List<String> asked(String model) {
            return rows.stream().filter(row -> row.model().equals(model)).map(row -> row.it().id()).toList();
        }
    }

    @Test
    void fourAreAskedAtOnceEachCaseOnceAndTheCeilingHoldsForWhatIsStillRunning() {
        // One call of the dear model holds half of it, so those go out one by one.
        Purse purse = new Purse(got("Dạ."), most -> new BigDecimal("0.001")).measured("1");

        assertThat(purse.four.getCount()).isZero();
        String[] each = cases.all().stream().map(Case::id).toArray(String[]::new);
        assertThat(purse.asked("gemini-3.5-flash-lite")).containsExactlyInAnyOrder(each);
        assertThat(purse.asked("gemini-3.8-flash")).containsExactlyInAnyOrder(each);
        assertThat(purse.highest).isLessThanOrEqualTo(new BigDecimal("1"));
        assertThat(purse.note).isEmpty();
    }

    @Test
    void noCallStartsThatCouldPassTheCeiling() {
        Purse purse = new Purse(got("Dạ."), most -> most).measured("1");

        assertThat(purse.paid).isEqualByComparingTo(purse.highest).isLessThanOrEqualTo(new BigDecimal("1"));
        assertThat(purse.rows).isNotEmpty().hasSizeLessThan(cases.all().size());
        assertThat(purse.note).contains("Stopped before ", "one more call could pass the ceiling");
    }

    @Test
    void aModelThatDoesNotAnswerIsLeftAloneAndTheNextIsAsked() {
        Purse purse = new Purse(new Got("TIMEOUT", "", List.of(), List.of()), most -> BigDecimal.ZERO).measured("2");

        for (String model : List.of("gemini-3.5-flash-lite", "gemini-3.8-flash")) {
            // Those already on their way when the last one fails still come in.
            assertThat(purse.asked(model)).hasSizeBetween(MeasureFilmAssistant.SILENT,
                    MeasureFilmAssistant.SILENT + MeasureFilmAssistant.AT_ONCE - 1);
            assertThat(purse.note).containsOnlyOnce("No more calls to " + model);
        }
    }

    @Test
    void theMostACallCanCostIsReckonedFromEveryByteAndTheLongestAnswer() {
        LlmSlotRequest request = new LlmSlotRequest("film-assistant", "a", "ế", "{}", 0.0);

        // 6 bytes in at 1.50 and 65,536 tokens out at 7.50 for a million.
        assertThat(MeasureFilmAssistant.most("gemini-3.8-flash", request)).isEqualByComparingTo("0.491529");
    }
}
