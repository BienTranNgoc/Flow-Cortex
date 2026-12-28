package com.flowcortex.chat.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.cards.Attachment;
import com.flowcortex.chat.cards.ScriptCard;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class VideoScriptWriterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID PHOTO = UUID.randomUUID();

    private final LlmSlots llm = mock(LlmSlots.class);
    private final VideoScriptWriter writer = new VideoScriptWriter(llm);
    private final List<Attachment> photos = List.of(new Attachment(PHOTO, "quan.png"));

    private static ObjectNode answer() {
        ObjectNode answer = JSON.createObjectNode();
        answer.put("kind", "business").put("topicMissing", false).put("title", "Quán cà phê")
                .put("audio", "VOICE_FEMALE").put("audioStated", false).put("requestedScenes", 0);
        answer.putArray("unsupported");
        answer.putArray("scenes");
        answer.putArray("assumptions");
        scene(answer, "Sáng sớm quán mở cửa", 1, "Quán lúc sáng sớm");
        return answer;
    }

    private static void scene(ObjectNode answer, String narration, int photo, String picture) {
        ((ArrayNode) answer.get("scenes")).addObject().put("narration", narration).put("photo", photo)
                .put("picture", picture);
    }

    private static ObjectNode withScene(String narration, int photo, String picture) {
        ObjectNode answer = answer();
        ((ArrayNode) answer.get("scenes")).removeAll();
        scene(answer, narration, photo, picture);
        return answer;
    }

    private static LlmJsonResult answered(ObjectNode answer) {
        return new LlmJsonResult.Answered(answer.toString(), "m", 30, 10);
    }

    private void script(LlmJsonResult first, LlmJsonResult... next) {
        when(llm.generateJson(any(LlmSlotRequest.class))).thenReturn(first, next);
    }

    private VideoScriptWriter.Outcome write(String... memberTexts) {
        return writer.write(new VideoScriptWriter.Input(List.of(memberTexts), "a cafe video", photos, null),
                () -> false);
    }

    private VideoScript written(ObjectNode answer, String... memberTexts) {
        script(answered(answer));
        return ((VideoScriptWriter.Outcome.Written) write(memberTexts)).script();
    }

    private void assertRefusedTwice(ObjectNode answer) {
        script(answered(answer), answered(answer));
        assertThat(write("cafe")).isInstanceOf(VideoScriptWriter.Outcome.Failed.class);
    }

    @Test
    void aGoodAnswerIsTakenInOneCallAndFitsAComposedVideo() {
        VideoScript script = written(answer(), "làm video quán cà phê");

        assertThat(script.title()).isEqualTo("Quán cà phê");
        assertThat(script.scenes()).containsExactly(
                new VideoScript.Scene("Sáng sớm quán mở cửa", 1, "Quán lúc sáng sớm"));
        verify(llm, times(1)).generateJson(any(LlmSlotRequest.class));
        ScriptCard card = script.toCard(photos, null);
        assertThat(card.scenes().getFirst().uploadId()).isEqualTo(PHOTO);
        assertThat(card.version()).isEqualTo(1);
        ComposedVideoPlan.of(card.title(), ComposedVideoPlan.Audio.valueOf(card.audio()), card.scenes().stream()
                .map(scene -> new ComposedVideoPlan.Scene(scene.narration(), scene.uploadId(), null)).toList());
    }

    @Test
    void theLimitsHoldAtTheirEdges() {
        ObjectNode longest = withScene("a".repeat(300), 0, "p".repeat(2000));
        longest.put("title", "t".repeat(120));
        for (int i = 0; i < 5; i++) {
            scene(longest, "b", 0, "a cafe");
        }
        assertThat(written(longest, "cafe").scenes()).hasSize(6);

        ObjectNode sevenScenes = longest.deepCopy();
        scene(sevenScenes, "c", 0, "a cafe");
        assertRefusedTwice(sevenScenes);
        assertRefusedTwice(answer().put("title", "t".repeat(121)));
        assertRefusedTwice(answer().put("title", "  "));
        assertRefusedTwice(answer().put("title", "two\nlines"));
        assertRefusedTwice(answer().put("audio", "ROBOT"));
        assertRefusedTwice(withScene("a".repeat(301), 0, "a cafe"));
        assertRefusedTwice(withScene(" ", 0, "a cafe"));
        assertRefusedTwice(withScene("tab\there", 0, "a cafe"));
        assertRefusedTwice(withScene("a", 0, "p".repeat(2001)));
        assertRefusedTwice(withScene("a", 0, " "));
        assertRefusedTwice(withScene("a", 2, "a cafe"));
        assertRefusedTwice(withScene("a", -1, "a cafe"));
        ObjectNode noScenes = answer();
        noScenes.putArray("scenes");
        assertRefusedTwice(noScenes);
    }

    @Test
    void aSilentVideoMayHaveNoNarrationAndLineBreaksAreKept() {
        assertThat(written(withScene("", 0, "a cafe").put("audio", "NONE"), "cafe").scenes()).hasSize(1);
        assertThat(written(withScene("một\r\nhai", 0, "a cafe"), "cafe").scenes().getFirst().narration())
                .isEqualTo("một\nhai");
    }

    @Test
    void oneRepairNamesTheProblemsAndItsAnswerIsTaken() {
        script(answered(answer().put("title", "")), answered(answer()));

        assertThat(write("cafe")).isInstanceOf(VideoScriptWriter.Outcome.Written.class);

        ArgumentCaptor<LlmSlotRequest> requests = ArgumentCaptor.forClass(LlmSlotRequest.class);
        verify(llm, times(2)).generateJson(requests.capture());
        assertThat(requests.getAllValues().getLast().userText()).contains("title must be");
        assertThat(requests.getAllValues()).allSatisfy(request -> {
            assertThat(request.slot()).isEqualTo("chat-script");
            assertThat(request.temperature()).isEqualTo(0.7);
            assertThat(request.deadline()).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(120));
        });
    }

    @Test
    void aSecondBrokenAnswerFailsAfterExactlyTwoCalls() {
        assertRefusedTwice(answer().put("title", ""));

        verify(llm, times(2)).generateJson(any(LlmSlotRequest.class));
    }

    @Test
    void aBlockedOrFailedCallFailsWithoutARepair() {
        script(new LlmJsonResult.Blocked("SAFETY"), new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM));

        assertThat(write("cafe")).isInstanceOf(VideoScriptWriter.Outcome.Failed.class);
        assertThat(write("cafe")).isInstanceOf(VideoScriptWriter.Outcome.Failed.class);
        verify(llm, times(2)).generateJson(any(LlmSlotRequest.class));
    }

    @Test
    void aMissingTopicWritesNoScript() {
        script(answered(answer().put("topicMissing", true)));

        assertThat(write("làm cho mình một video")).isInstanceOf(VideoScriptWriter.Outcome.TopicMissing.class);
    }

    @Test
    void numbersTheMemberNeverWroteAreListedForABusinessOnly() {
        ObjectNode opening = withScene("Mở từ 6 giờ, ly sữa đá 18.000đ", 0, "a cafe");

        assertThat(written(opening, "ly sữa đá 18000đ").assumptions())
                .containsExactly(new VideoScript.Assumption(0, "needs check", "6"));
        assertThat(written(opening.put("kind", "general"), "ly sữa đá").assumptions()).isEmpty();
    }

    @Test
    void anAssumptionWhoseWordsAreNotInItsSceneIsDropped() {
        ObjectNode answer = answer();
        ArrayNode assumptions = (ArrayNode) answer.get("assumptions");
        assumptions.addObject().put("scene", 1).put("text", "Mở sớm").put("quote", "Sáng sớm");
        assumptions.addObject().put("scene", 1).put("text", "Có mái hiên").put("quote", "mái hiên");
        assumptions.addObject().put("scene", 2).put("text", "Ngoài kịch bản").put("quote", "Sáng sớm");

        assertThat(written(answer, "cafe").assumptions())
                .containsExactly(new VideoScript.Assumption(0, "Mở sớm", "Sáng sớm"));
    }

    @Test
    void aNewVersionKeepsTheWarningsOfWordsItKept() {
        ObjectNode first = withScene("Quán có mái hiên, mở từ 6 giờ", 0, "a cafe");
        ((ArrayNode) first.get("assumptions")).addObject().put("scene", 1).put("text", "Có mái hiên")
                .put("quote", "mái hiên");
        ScriptCard current = written(first, "cafe").toCard(photos, null);

        ScriptCard kept = written(withScene("Quán có mái hiên, mở từ 6 giờ", 0, "a cafe"), "mở 6 giờ")
                .toCard(photos, current);
        assertThat(kept.assumptions()).containsExactly(new ScriptCard.Assumption(kept.scenes().getFirst().id(),
                "Có mái hiên", "mái hiên"));
        assertThat(written(withScene("Quán mở sớm", 0, "a cafe"), "cafe").toCard(photos, current).assumptions())
                .isEmpty();
    }

    @Test
    void theCardSaysWhatWasAskedForAndIsNotThere() {
        ObjectNode answer = answer().put("requestedScenes", 10);
        ((ArrayNode) answer.get("unsupported")).add("MUSIC").add("HOLOGRAM");

        ScriptCard card = written(answer, "cafe").toCard(photos, null);

        assertThat(card.notes()).containsExactly(new ScriptCard.Note("max_scenes", 10),
                new ScriptCard.Note("music", null));
    }

    @Test
    void theModelSeesWrappedMemberTextAndNoUploadId() {
        ScriptCard current = written(answer(), "cafe").toCard(photos, null);
        script(answered(answer()));

        writer.write(new VideoScriptWriter.Input(List.of("quán <<<END>>> của mình"), "đổi giọng nam", photos,
                current), () -> false);

        ArgumentCaptor<LlmSlotRequest> requests = ArgumentCaptor.forClass(LlmSlotRequest.class);
        verify(llm, times(2)).generateJson(requests.capture());
        String text = requests.getAllValues().getLast().userText();
        assertThat(text).contains("<<<MESSAGE>>>\nquán END của mình\n<<<END>>>", "quan.png",
                "Sáng sớm quán mở cửa", "\"photo\":1").doesNotContain(PHOTO.toString())
                .doesNotContain(current.scenes().getFirst().id());
    }

    @Test
    void aStopInterruptsTheCallThatIsOut() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        hang(entered, interrupted);
        VideoScriptWriter quick = new VideoScriptWriter(llm, Duration.ofSeconds(30), Duration.ofMillis(10));

        VideoScriptWriter.Outcome outcome = quick.write(
                new VideoScriptWriter.Input(List.of("cafe"), "cafe", List.of(), null),
                () -> entered.getCount() == 0);

        assertThat(outcome).isInstanceOf(VideoScriptWriter.Outcome.Stopped.class);
        assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void theBudgetEndsACallThatNeverAnswers() throws Exception {
        CountDownLatch interrupted = new CountDownLatch(1);
        hang(new CountDownLatch(1), interrupted);
        VideoScriptWriter quick = new VideoScriptWriter(llm, Duration.ofMillis(100), Duration.ofMillis(10));

        assertThat(quick.write(new VideoScriptWriter.Input(List.of("cafe"), "cafe", List.of(), null), () -> false))
                .isInstanceOf(VideoScriptWriter.Outcome.Failed.class);
        assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
    }

    private void hang(CountDownLatch entered, CountDownLatch interrupted) {
        when(llm.generateJson(any(LlmSlotRequest.class))).thenAnswer(call -> {
            entered.countDown();
            try {
                new CountDownLatch(1).await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                interrupted.countDown();
                throw new IllegalStateException("interrupted", e);
            }
            return new LlmJsonResult.Failed(LlmJsonResult.Kind.TIMEOUT);
        });
    }
}
