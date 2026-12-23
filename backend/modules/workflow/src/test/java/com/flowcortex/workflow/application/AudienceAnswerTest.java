package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.workflow.application.VirtualAudience.Reaction;
import com.flowcortex.workflow.application.VirtualAudience.Viewer;
import java.text.Normalizer;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Which answers and reasons may be shown; line 7 of the script is empty, so nobody can leave there. */
class AudienceAnswerTest {

    private static final Set<Integer> READABLE = Set.of(1, 2, 5, 8);
    private static final String REASON = "Câu mở đầu chưa nói clip về gì";

    private final ObjectMapper json = new ObjectMapper();

    private ObjectNode entry(String viewer, Integer index, String reason) {
        return json.createObjectNode().put("viewer", viewer).put("stays", index == null).put("index", index)
                .put("reason", reason);
    }

    /** Five usable entries, not in the fixed order; the first is the ad skipper leaving at line 5. */
    private ArrayNode answer() {
        return json.createArrayNode()
                .add(entry("ad_skipper", 5, REASON))
                .add(entry("fast_scroller", 2, REASON))
                .add(entry("half_listener", null, REASON))
                .add(entry("detail_seeker", 5, REASON))
                .add(entry("story_follower", null, REASON));
    }

    private List<Reaction> read(ArrayNode answer) {
        return AudienceAnswer.read(json, answer.toString(), READABLE);
    }

    private String shown(String reason) {
        ArrayNode answer = answer();
        answer.set(0, entry("ad_skipper", 5, reason));
        Reaction adSkipper = read(answer).get(3);
        assertThat(adSkipper.viewer()).isEqualTo(Viewer.AD_SKIPPER);
        assertThat(adSkipper.leavesAt()).isEqualTo(5);
        return adSkipper.reason();
    }

    @Test
    void aCompleteAnswerIsReadInTheFixedOrder() {
        assertThat(read(answer())).containsExactly(
                new Reaction(Viewer.FAST_SCROLLER, 2, REASON),
                new Reaction(Viewer.STORY_FOLLOWER, null, REASON),
                new Reaction(Viewer.DETAIL_SEEKER, 5, REASON),
                new Reaction(Viewer.AD_SKIPPER, 5, REASON),
                new Reaction(Viewer.HALF_LISTENER, null, REASON));
    }

    @Test
    void aViewerWhoStaysHasNoLineWhateverIndexTheAiAdds() {
        ArrayNode answer = answer();
        answer.set(2, entry("half_listener", 31, REASON).put("stays", true));

        assertThat(read(answer).get(4)).isEqualTo(new Reaction(Viewer.HALF_LISTENER, null, REASON));
    }

    @Test
    void aMissingRepeatedOrUnknownViewerMakesTheAnswerUnusable() {
        ArrayNode missing = answer();
        missing.remove(0);
        ArrayNode instead = answer();
        instead.set(0, entry("fast_scroller", 5, REASON));
        ArrayNode twice = answer().add(entry("fast_scroller", 2, REASON));
        ArrayNode unknown = answer().add(entry("critic", 2, REASON));

        for (ArrayNode answer : List.of(missing, instead, twice, unknown, json.createArrayNode())) {
            assertThat(read(answer)).isNull();
        }
    }

    @Test
    void leavingAtALineThatDoesNotExistOrIsEmptyMakesTheAnswerUnusable() {
        ArrayNode noSuchLine = answer();
        noSuchLine.set(0, entry("ad_skipper", 31, REASON));
        ArrayNode emptyLine = answer();
        emptyLine.set(0, entry("ad_skipper", 7, REASON));
        ArrayNode noLine = answer();
        noLine.set(0, entry("ad_skipper", null, REASON).put("stays", false));
        ArrayNode tooLarge = answer();
        tooLarge.set(0, entry("ad_skipper", 5, REASON).put("index", 4_294_967_301L));
        ArrayNode undecided = answer();
        undecided.set(0, entry("ad_skipper", 5, REASON).put("stays", "no"));

        for (ArrayNode answer : List.of(noSuchLine, emptyLine, noLine, tooLarge, undecided)) {
            assertThat(read(answer)).isNull();
        }
    }

    @Test
    void anythingButAListIsUnusable() {
        for (String answer : new String[] {null, "", "Mọi người đều ở lại", "{\"viewer\":\"ad_skipper\"}",
            "[1,2,3,4,5]"}) {
            assertThat(AudienceAnswer.read(json, answer, READABLE)).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "nên giảm còn 99 nghìn",
        "giảm còn chín mươi chín nghìn",
        "giảm còn chín mươi chín đồng",
        "Bớt năm đồng cũng vẫn đắt",
        "Giá cả TRIỆU đồng nghe đã ngại",
        "Một nửa  giá thì nghe quá",
        "Thấy chữ miễn phí là biết quảng cáo",
        "Giảm tới ５ phần nghe không thật",
        "Đắt quá, tận mấy $ liền",
        "Chỉ được vài % là cùng",
        "Xem thêm ở shopee.vn/abc nhé",
        "Vào https://t.me để xem tiếp",
        "Nghe như 广告 vậy",
        "Nghe như реклама vậy",
        "dở như hạch",
        "Nói NGU quá",
        "the opening is boring",
        "Doan nay chan qua",
        "   "})
    void aReasonThatFailsTheCheckIsHiddenAndTheLineIsKept(String reason) {
        assertThat(shown(reason)).isNull();
        assertThat(shown(Normalizer.normalize(reason, Normalizer.Form.NFD))).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Một câu mở đầu chưa nói clip về gì",
        "Hai câu liền nói cùng một ý...",
        "Chưa đủ rõ, người nguội dần",
        "Nói chưa tỉ mỉ nên vẫn mơ hồ",
        "Kể không tỷ mỉ, tỷ lệ cũng khó hiểu",
        "Năm ý dồn một câu, tôi không đồng ý",
        "Câu này dài.Nghe mệt",
        "Lời chào hàng đến hơi sớm."})
    void anOrdinaryReasonIsShownComposed(String reason) {
        assertThat(shown(reason)).isEqualTo(reason);
        assertThat(shown(Normalizer.normalize(reason, Normalizer.Form.NFD))).isEqualTo(reason);
    }

    @Test
    void aReasonMayHaveUpToOneHundredTwentyCharacters() {
        String longest = "ấ".repeat(120);

        assertThat(shown(longest)).isEqualTo(longest);
        assertThat(shown(Normalizer.normalize(longest, Normalizer.Form.NFD))).isEqualTo(longest);
        assertThat(shown(longest + "ấ")).isNull();
    }

    @Test
    void aMissingReasonIsHiddenAndAnAnswerWithoutAnyReasonIsUnusable() {
        assertThat(shown(null)).isNull();

        ArrayNode answer = answer();
        answer.forEach(entry -> ((ObjectNode) entry).put("reason", "chỉ 99 nghìn"));
        assertThat(read(answer)).isNull();
    }
}
