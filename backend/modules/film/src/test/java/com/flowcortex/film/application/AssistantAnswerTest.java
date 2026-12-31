package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.application.AssistantAnswer.Drop;
import com.flowcortex.film.application.AssistantAnswer.Reason;
import com.flowcortex.film.application.AssistantChoices.Choice;
import com.flowcortex.film.application.FilmAssistant.Kind;
import com.flowcortex.film.application.FilmAssistant.Proposal;
import com.flowcortex.film.domain.ScriptCheck;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class AssistantAnswerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID SCENE = UUID.randomUUID();
    private static final UUID GIRL = UUID.randomUUID();
    private static final UUID LINE = UUID.randomUUID();
    private static final List<Choice> CHOICES = List.of(
            new Choice("LOOK 1", Kind.LOOK, GIRL, 2, 300, "áo đỏ"),
            new Choice("LOOK ALL", Kind.LOOK, null, null, 300, null),
            new Choice("PICTURE 5", Kind.PICTURE, SCENE, 3, 300, "đèn lồng đỏ"),
            new Choice("LINE 14", Kind.LINE, LINE, 1, 240, "Dạ."),
            new Choice("CLIP 6", Kind.CLIP, SCENE, 1, 0, null),
            new Choice("CARD 3", Kind.CARD, SCENE, null, 60, "Nửa đêm"),
            new Choice("TRY 2", Kind.TRY, SCENE, 4, 300, "trăng tròn"));

    private final ObjectNode answer = JSON.createObjectNode().put("reply", "Bạn bấm nút bên dưới.");
    private final ArrayNode actions = answer.putArray("actions");

    private AssistantAnswerTest action(String pick, String words) {
        actions.addObject().put("pick", pick).put("words", words);
        return this;
    }

    private AssistantAnswer read() {
        return AssistantAnswer.read(answer.toString(), CHOICES).orElseThrow();
    }

    private static Drop drop(Kind kind, Reason reason) {
        return new Drop(kind, reason);
    }

    @Test
    void aPickGetsItsIdAndItsTriesFromTheListAndNeverFromTheModel() {
        actions.addObject().put("pick", "LOOK 1").put("words", " áo   xanh ").put("id", UUID.randomUUID().toString())
                .put("credits", 1).put("after", 99);

        AssistantAnswer read = read();

        assertThat(read.reply()).isEqualTo("Bạn bấm nút bên dưới.");
        assertThat(read.proposals()).containsExactly(new Proposal(Kind.LOOK, GIRL, "áo xanh", 2));
        assertThat(read.drops()).isEmpty();
    }

    @Test
    void theWordsAreThoseThePressKeepsWithinItsLimit() {
        String note = "Bé Na [thì thầm] mặc áo xanh.\n" + "a".repeat(400);
        action("LOOK 1", note).action("LINE 14", "b".repeat(241)).action("CARD 3", " {Sáng}  hôm sau 🌅");

        List<Proposal> proposals = read().proposals();

        assertThat(proposals.get(0).words()).startsWith("Bé Na mặc áo xanh. aaa").hasSize(300)
                .isEqualTo(ScriptCheck.typed(note, 300)).isEqualTo(ScriptCheck.typed(proposals.get(0).words(), 300));
        assertThat(proposals.get(1).words()).hasSize(240);
        assertThat(proposals.get(2).words()).isEqualTo("Sáng hôm sau");
    }

    @Test
    void onlyAPressThatKeepsWhatIsInUseNeedsNoWords() {
        action("PICTURE 5", " ").action("CLIP 6", "máy quay chậm hơn").action("LOOK 1", "[cười]")
                .action("LINE 14", "").action("CARD 3", "🌅");

        AssistantAnswer read = read();

        assertThat(read.proposals()).containsExactly(new Proposal(Kind.PICTURE, SCENE, null, 3),
                new Proposal(Kind.CLIP, SCENE, null, 1));
        assertThat(read.drops()).containsExactly(drop(Kind.CLIP, Reason.WORDS_LEFT_OUT),
                drop(Kind.LOOK, Reason.NO_WORDS), drop(Kind.LINE, Reason.NO_WORDS), drop(Kind.CARD, Reason.NO_WORDS));
    }

    @Test
    void aChangeOfAShotSceneNeedsWordsOtherThanThoseTriedLast() {
        action("TRY 2", " ").action("TRY 2", "Trăng  tròn").action("TRY 2", "trăng khuyết");

        AssistantAnswer read = read();

        assertThat(read.proposals()).containsExactly(new Proposal(Kind.TRY, SCENE, "trăng khuyết", 4));
        assertThat(read.drops()).containsExactly(drop(Kind.TRY, Reason.NO_WORDS), drop(Kind.TRY, Reason.SAME_WORDS));
    }

    @Test
    void wordsThatAreCleanedAwayAreNotLostInSilence() {
        action("PICTURE 5", "[sáng hơn]");

        AssistantAnswer read = read();

        assertThat(read.proposals()).containsExactly(new Proposal(Kind.PICTURE, SCENE, null, 3));
        assertThat(read.drops()).containsExactly(drop(Kind.PICTURE, Reason.WORDS_LEFT_OUT));
    }

    @Test
    void anAnswerIsNotReadWithoutEnd() {
        for (int i = 0; i < 500; i++) {
            action("SHOOT", "");
        }

        assertThat(read().drops()).hasSize(10);
    }

    @Test
    void aCardTextThePressWouldRefuseIsNotProposed() {
        for (String refused : List.of("a".repeat(61), "Sông\nnúi", "日本")) {
            actions.removeAll();
            action("CARD 3", refused);

            assertThat(read().proposals()).as(refused).isEmpty();
            assertThat(read().drops()).containsExactly(drop(Kind.CARD, Reason.NO_WORDS));
        }
    }

    @Test
    void theWordsInUseAreNoChangeAlsoInOtherCapitalsButForACard() {
        action("LOOK 1", "Áo Đỏ").action("PICTURE 5", "đèn lồng  đỏ").action("LINE 14", "DẠ.")
                .action("CARD 3", "NỬA ĐÊM");

        AssistantAnswer read = read();

        assertThat(read.proposals()).containsExactly(new Proposal(Kind.CARD, SCENE, "NỬA ĐÊM", null));
        assertThat(read.drops()).containsExactly(drop(Kind.LOOK, Reason.SAME_WORDS),
                drop(Kind.PICTURE, Reason.SAME_WORDS), drop(Kind.LINE, Reason.SAME_WORDS));

        actions.removeAll();
        action("CARD 3", "Nửa đêm");
        assertThat(read().drops()).containsExactly(drop(Kind.CARD, Reason.SAME_WORDS));
    }

    @Test
    void whatIsNotOnTheListIsDroppedWithTheKindItNames() {
        action("PICTURE 6", "sáng hơn").action("SHOOT", "").action("picture 5", "sáng hơn").action("", "a");
        actions.add("PICTURE 5");

        AssistantAnswer read = read();

        assertThat(read.proposals()).isEmpty();
        assertThat(read.drops()).containsExactly(drop(Kind.PICTURE, Reason.NOT_OFFERED),
                drop(null, Reason.NOT_OFFERED), drop(null, Reason.NOT_OFFERED), drop(null, Reason.NOT_OFFERED),
                drop(null, Reason.NOT_OFFERED));
    }

    @Test
    void anItemIsProposedOnceAndNoMoreThanThreeAre() {
        action("LOOK 1", "áo xanh").action("LOOK 1", "áo vàng").action("LOOK ALL", "màu ấm")
                .action("LOOK ALL", "màu lạnh").action("PICTURE 5", "").action("LINE 14", "Vâng ạ.");

        AssistantAnswer read = read();

        assertThat(read.proposals()).extracting(Proposal::words).containsExactly("áo xanh", "màu ấm", null);
        assertThat(read.drops()).containsExactly(drop(Kind.LOOK, Reason.SAME_ITEM), drop(Kind.LOOK, Reason.SAME_ITEM),
                drop(Kind.LINE, Reason.TOO_MANY));
    }

    @Test
    void withoutAReplyThereIsNoAnswer() {
        for (String none : List.of("", "no json", "[]", "\"text\"", "{}", "{\"reply\":\" \"}", "{\"reply\":5}",
                "{\"actions\":[]}")) {
            assertThat(AssistantAnswer.read(none, CHOICES)).as(none).isEmpty();
        }
    }

    @Test
    void withoutActionsTheReplyStandsAloneCutToItsLimit() {
        answer.remove("actions");
        answer.put("reply", " Phim dài\n11 giây.\u0007 " + "ế".repeat(700));

        AssistantAnswer read = read();

        assertThat(read.reply()).startsWith("Phim dài\n11 giây.").hasSize(600).doesNotContain("\u0007");
        assertThat(read.proposals()).isEmpty();
        assertThat(read.drops()).isEmpty();
    }

    @Test
    void noWordsAreInTheTextOfAnAnswer() {
        action("LOOK 1", "áo xanh").action("LINE 14", "Dạ.");

        assertThat(read().toString() + read().proposals() + read().drops()).contains("LINE:SAME_WORDS")
                .doesNotContain("áo", "Dạ", "Bạn bấm");
    }
}
