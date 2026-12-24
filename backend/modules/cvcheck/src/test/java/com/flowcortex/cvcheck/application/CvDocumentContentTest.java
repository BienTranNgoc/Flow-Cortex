package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.cvcheck.application.CvDocumentContent.CvItem;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSection;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSuggestionState;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CvDocumentContentTest {

    private static CvSection section(String id, String title, CvItem... items) {
        return new CvSection(id, "SKILLS", title, List.of(items));
    }

    private static CvItem item(String id, String text) {
        return new CvItem(id, false, text);
    }

    private static CvDocumentContent check(List<CvSection> sections) {
        return CvDocumentContent.checked(sections, List.of(), Set.of("g1", "g2"));
    }

    private static void accepted(List<CvSection> sections) {
        assertThatCode(() -> check(sections)).doesNotThrowAnyException();
    }

    private static void refused(List<CvSection> sections) {
        assertThatThrownBy(() -> check(sections)).isInstanceOf(CvCheckProblem.class)
                .hasMessageContaining("cv-document-invalid");
    }

    private static List<CvSection> sections(int count) {
        return IntStream.range(0, count).mapToObj(i -> section("s" + i, "")).toList();
    }

    private static List<CvSection> withItems(int count, int chars) {
        CvItem[] items = IntStream.range(0, count).mapToObj(i -> item("i" + i, "a".repeat(chars)))
                .toArray(CvItem[]::new);
        return List.of(section("s", "", items));
    }

    @Test
    void acceptsEachLimitAtItsValueAndRefusesOneMore() {
        accepted(sections(100));
        refused(sections(101));
        accepted(withItems(1_000, 1));
        refused(withItems(1_001, 1));
        accepted(withItems(1, 5_000));
        refused(withItems(1, 5_001));
        accepted(List.of(section("s", "t".repeat(200))));
        refused(List.of(section("s", "t".repeat(201))));
        accepted(withItems(12, 5_000));
        List<CvSection> over = new ArrayList<>(withItems(12, 5_000));
        over.add(section("extra", "x"));
        refused(over);
    }

    @Test
    void refusesDuplicateAndMalformedIdsAndUnknownKinds() {
        refused(List.of(section("a", ""), section("a", "")));
        refused(List.of(section("a", "", item("a", "x"))));
        refused(List.of(section("a", "", item("i", "x"), item("i", "y"))));
        refused(List.of(section("has space", "")));
        refused(List.of(section("x".repeat(65), "")));
        refused(List.of(section("", "")));
        refused(List.of(new CvSection("a", "HOBBY", "", List.of())));
        refused(List.of(new CvSection("a", null, "", List.of())));
        refused(List.of(new CvSection("a", "OTHER", "", null)));
        refused(null);
    }

    @Test
    void acceptsAnEmptiedCv() {
        assertThat(check(List.of()).sections()).isEmpty();
        assertThat(CvDocumentContent.checked(List.of(), null, Set.of()).states()).isEmpty();
    }

    @Test
    void removesControlCharactersButKeepsLineBreaksAndTabs() {
        CvDocumentContent content = check(List.of(section("s", "Sk\u0000ills", item("i", "a\u0000\u0007\r\n\tb"))));

        assertThat(content.sections().getFirst().title()).isEqualTo("Skills");
        assertThat(content.sections().getFirst().items().getFirst().text()).isEqualTo("a\n\tb");
    }

    @Test
    void keepsAppliedAndRejectedStatesOfKnownSuggestions() {
        CvDocumentContent content = CvDocumentContent.checked(List.of(), List.of(
                new CvSuggestionState("g1", "APPLIED", "i1", "old", "new"),
                new CvSuggestionState("g2", "REJECTED", "i1", "old", "new")), Set.of("g1", "g2"));

        assertThat(content.states()).containsExactly(
                new CvSuggestionState("g1", "APPLIED", "i1", "old", "new"),
                new CvSuggestionState("g2", "REJECTED", null, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"g9:REJECTED:i1", "g1:PENDING:i1", "g1:APPLIED:bad id", "g1:APPLIED:"})
    void refusesAStateThatIsUnknownOrIncomplete(String state) {
        String[] parts = state.split(":", -1);

        assertThatThrownBy(() -> CvDocumentContent.checked(List.of(),
                List.of(new CvSuggestionState(parts[0], parts[1], parts[2], "a", "b")), Set.of("g1")))
                .hasMessageContaining("cv-document-invalid");
    }

    @Test
    void refusesTwoStatesForOneSuggestionAndAnAppliedStateWithoutItsTexts() {
        CvSuggestionState rejected = new CvSuggestionState("g1", "REJECTED", null, null, null);

        assertThatThrownBy(() -> CvDocumentContent.checked(List.of(), List.of(rejected, rejected), Set.of("g1")))
                .hasMessageContaining("cv-document-invalid");
        assertThatThrownBy(() -> CvDocumentContent.checked(List.of(),
                List.of(new CvSuggestionState("g1", "APPLIED", "i1", null, "b")), Set.of("g1")))
                .hasMessageContaining("cv-document-invalid");
    }
}
