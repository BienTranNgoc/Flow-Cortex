package com.flowcortex.workflow.application;

import static com.flowcortex.workflow.application.DubFixtures.dub;
import static com.flowcortex.workflow.application.DubFixtures.slots;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.application.WordingSuggestions.Pair;
import com.flowcortex.workflow.application.WordingSuggestions.Status;
import com.flowcortex.workflow.application.provider.DubProperties;
import com.flowcortex.workflow.domain.DubRule;
import com.flowcortex.workflow.domain.DubRuleSuggestion;
import com.flowcortex.workflow.domain.ReviewTask;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.DubRuleRepository;
import com.flowcortex.workflow.infrastructure.DubRuleSuggestionRepository;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

/** What an approved review leads to: when the AI is asked, what is kept of its answer, and what the owner reads. */
@ExtendWith(OutputCaptureExtension.class)
class WordingSuggesterTest {

    private static final Instant NOW = Instant.parse("2026-12-23T08:00:00Z");
    private static final Duration WINDOW = Duration.ofSeconds(440 + 60);
    private static final UUID OWNER = UUID.randomUUID();
    private static final String SLOT = "dub-translate";
    private static final String DRAFT = segments("Gia nhân, xem này", "Nấu rất là nhanh");
    private static final String EDITED = segments("Cả nhà ơi, xem này", "Nấu rất là nhanh");

    private final ReviewTaskRepository reviewTasks = mock(ReviewTaskRepository.class);
    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final DubRuleRepository rules = mock(DubRuleRepository.class);
    private final DubRuleSuggestionRepository suggestions = mock(DubRuleSuggestionRepository.class);
    private final LlmSlots llm = slots();
    private final UUID runId = UUID.randomUUID();

    private static String segments(String first, String second) {
        return "{\"segments\":[{\"index\":1,\"startMs\":0,\"endMs\":3000,\"zh\":\"家人们看这个\",\"vi\":\"" + first
                + "\"},{\"index\":2,\"startMs\":3000,\"endMs\":6000,\"zh\":\"煮得很快\",\"vi\":\"" + second + "\"}]}";
    }

    private static String pair(int index, String zh, String vi) {
        return "{\"index\":" + index + ",\"zh\":\"" + zh + "\",\"vi\":\"" + vi + "\"}";
    }

    private static LlmJsonResult answered(String json) {
        return new LlmJsonResult.Answered(json, "gemini-3.5-flash-lite", 10, 10);
    }

    private LlmJsonResult ask() {
        return llm.generateJson(eq(SLOT), anyString(), anyString());
    }

    private void verifyNothingAsked() {
        verify(llm, never()).generateJson(anyString(), anyString(), anyString());
    }

    private ReviewTask pendingTask(String draft) {
        ReviewTask task = new ReviewTask(UUID.randomUUID(), runId, UUID.randomUUID(), "APPROVAL_CHECKPOINT", draft,
                NOW, NOW.plus(Duration.ofDays(7)), null);
        when(reviewTasks.findById(task.getId())).thenReturn(Optional.of(task));
        when(reviewTasks.findByRunId(runId)).thenReturn(List.of(task));
        givenRun(null);
        return task;
    }

    private void givenRun(String options) {
        WorkflowRun run = new WorkflowRun(runId, UUID.randomUUID(), OWNER, "clip.mp4", options, NOW);
        when(runs.findById(runId)).thenReturn(Optional.of(run));
        when(runs.findByIdAndOwnerId(runId, OWNER)).thenReturn(Optional.of(run));
    }

    private ReviewTask approvedTask(String draft, String approved) {
        ReviewTask task = pendingTask(draft);
        task.approve(OWNER, approved, NOW);
        return task;
    }

    private void suggest(ReviewTask task, DubProperties dub, Instant at) {
        new WordingSuggester(reviewTasks, runs, rules, suggestions, llm, dub, Runnable::run,
                Clock.fixed(at, ZoneOffset.UTC))
                .on(new ReviewTaskApprovedEvent(task.getId(), runId, "unused", null));
    }

    private DubRuleSuggestion suggested(ReviewTask task) {
        suggest(task, dub(), NOW);
        ArgumentCaptor<DubRuleSuggestion> stored = ArgumentCaptor.forClass(DubRuleSuggestion.class);
        verify(suggestions).insertIfAbsent(stored.capture());
        return stored.getValue();
    }

    private WordingSuggestions.Suggestions read(DubProperties dub, Instant at) {
        return new WordingSuggestions(runs, reviewTasks, rules, suggestions, llm, dub,
                Clock.fixed(at, ZoneOffset.UTC)).get(OWNER, runId);
    }

    @Test
    void onlyTheEditedLinesAreSentAndACheckedPairIsStored() {
        when(ask()).thenReturn(answered("[" + pair(1, "家人们", "Cả nhà ơi") + "]"));

        DubRuleSuggestion stored = suggested(approvedTask(DRAFT, EDITED));

        assertThat(stored.getRunId()).isEqualTo(runId);
        assertThat(stored.isFailed()).isFalse();
        assertThat(stored.getPairs()).isEqualTo("[{\"zh\":\"家人们\",\"vi\":\"cả nhà ơi\"}]");
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(llm).generateJson(eq(SLOT), prompt.capture(), anyString());
        assertThat(prompt.getValue()).endsWith("[{\"index\":1,\"zh\":\"家人们看这个\",\"draft\":\"Gia nhân, xem này\","
                + "\"approved\":\"Cả nhà ơi, xem này\"}]").doesNotContain("煮得很快");
    }

    @Test
    void theFirstThreeUsablePairsAreKeptWithoutKnownOnesAndRepeats() {
        when(rules.findByOwnerIdOrderByCreatedAtDescIdDesc(OWNER)).thenReturn(List.of(
                new DubRule(UUID.randomUUID(), OWNER, "家人们", "cả nhà ơi", false, NOW),
                new DubRule(UUID.randomUUID(), OWNER, "家人", "cả nhà", true, NOW)));
        when(ask()).thenReturn(answered("[" + String.join(",",
                pair(1, "家人们", "cả nhà ơi"), pair(1, "家人", "cả nhà"), pair(9, "家人们", "nhà ơi"),
                "{\"index\":1,\"zh\":\"家人们\"}", pair(1, "再见", "nhà ơi"), pair(1, "家人们", "nhà ơi"),
                pair(1, "家人们", "Nhà  ơi"), pair(1, "家人们", "nhà"), pair(1, "看这个", "ơi, xem này"),
                pair(1, "人们", "cả")) + "]"));

        assertThat(suggested(approvedTask(DRAFT, EDITED)).getPairs()).isEqualTo("[{\"zh\":\"家人们\",\"vi\":\"nhà ơi\"},"
                + "{\"zh\":\"家人们\",\"vi\":\"nhà\"},{\"zh\":\"看这个\",\"vi\":\"ơi, xem này\"}]");
    }

    @Test
    void aSalesRunNeverGetsItsProductOrAPriceSuggested() {
        ReviewTask task = approvedTask(DRAFT, segments("Chỉ 199 nghìn thôi cả nhà, nồi mini đây", "Nấu rất là nhanh"));
        givenRun("{\"voice\":\"female\",\"sales\":{\"product\":\"Nồi mini\",\"price\":199000}}");
        when(ask()).thenReturn(answered("[" + String.join(",",
                pair(1, "看这个", "chỉ 199 nghìn"), pair(1, "看这个", "nồi mini đây"), pair(1, "家人们", "cả nhà"))
                + "]"));

        assertThat(suggested(task).getPairs()).isEqualTo("[{\"zh\":\"家人们\",\"vi\":\"cả nhà\"}]");
    }

    @Test
    void theAiIsNotAskedWithoutAnApprovedEditOfADubReview() {
        ReviewTask rejected = pendingTask(DRAFT);
        rejected.reject(OWNER, NOW);

        suggest(rejected, dub(), NOW);
        suggest(approvedTask(DRAFT, null), dub(), NOW);
        suggest(approvedTask(DRAFT, DRAFT), dub(), NOW);
        suggest(approvedTask(DRAFT, segments("Gia nhân, xem này ", "")), dub(), NOW);
        assertThat(read(dub(), NOW).status()).isEqualTo(Status.NONE);
        suggest(approvedTask("a script", "another script"), dub(), NOW);
        assertThat(read(dub(), NOW).status()).isEqualTo(Status.NONE);

        verifyNothingAsked();
        verify(suggestions, never()).insertIfAbsent(any());
    }

    @Test
    void theAiIsNotAskedWithDubbingOffASecondTimeOrTooLate() {
        ReviewTask task = approvedTask(DRAFT, EDITED);

        suggest(task, dub(false, 13), NOW);
        suggest(task, dub(), NOW.plus(WINDOW));
        when(suggestions.existsById(runId)).thenReturn(true);
        suggest(task, dub(), NOW);

        verifyNothingAsked();
        verify(suggestions, never()).insertIfAbsent(any());
    }

    @Test
    void aFailureOrAnUnreadableAnswerIsStoredAsFailedAndLoggedWithoutText(CapturedOutput output) {
        when(ask()).thenReturn(new LlmJsonResult.Failed(LlmJsonResult.Kind.QUOTA_EXCEEDED),
                answered("Cả nhà ơi 家人们"), new LlmJsonResult.Blocked("SAFETY"));
        ReviewTask task = approvedTask(DRAFT, EDITED);

        suggest(task, dub(), NOW);
        suggest(task, dub(), NOW);
        suggest(task, dub(), NOW);

        ArgumentCaptor<DubRuleSuggestion> stored = ArgumentCaptor.forClass(DubRuleSuggestion.class);
        verify(suggestions, times(3)).insertIfAbsent(stored.capture());
        assertThat(stored.getAllValues()).allSatisfy(suggestion -> {
            assertThat(suggestion.isFailed()).isTrue();
            assertThat(suggestion.getPairs()).isEqualTo("[]");
        });
        assertThat(output).contains("outcome=failed").doesNotContain("家人们").doesNotContain("nhà");
    }

    @Test
    void aDatabaseFailureNeverLeavesTheListener(CapturedOutput output) {
        when(ask()).thenReturn(answered("[]"));
        when(suggestions.insertIfAbsent(any())).thenThrow(new DataAccessResourceFailureException("pairs 家人们"));
        ReviewTask task = approvedTask(DRAFT, EDITED);

        assertThatCode(() -> suggest(task, dub(), NOW)).doesNotThrowAnyException();

        assertThat(output).contains("outcome=not_stored").doesNotContain("家人们");
    }

    @Test
    void untilSomethingIsStoredTheOwnerReadsLookingOnlyWhileAnAnswerCanStillCome() {
        approvedTask(DRAFT, EDITED);

        assertThat(read(dub(), NOW).status()).isEqualTo(Status.LOOKING);
        assertThat(read(dub(), NOW.plus(WINDOW).minusMillis(1)).status()).isEqualTo(Status.LOOKING);
        assertThat(read(dub(), NOW.plus(WINDOW)).status()).isEqualTo(Status.NONE);
        assertThat(read(dub(false, 13), NOW).status()).isEqualTo(Status.NONE);
    }

    @Test
    void aStoredAnswerIsReadWithWhatTheOwnerDecidedSince() {
        approvedTask(DRAFT, EDITED);
        when(suggestions.findById(runId)).thenReturn(Optional.of(new DubRuleSuggestion(runId, false,
                "[{\"zh\":\"家人们\",\"vi\":\"cả nhà ơi\"},{\"zh\":\"看这个\",\"vi\":\"xem nè\"}]", NOW)));
        when(rules.findByOwnerIdOrderByCreatedAtDescIdDesc(OWNER)).thenReturn(List.of(
                new DubRule(UUID.randomUUID(), OWNER, "家人们", "cả nhà ơi", true, NOW),
                new DubRule(UUID.randomUUID(), OWNER, "家人们", "mọi người ơi", false, NOW)));

        assertThat(read(dub(), NOW)).isEqualTo(new WordingSuggestions.Suggestions(Status.READY, List.of(
                new Pair("家人们", "cả nhà ơi", "mọi người ơi", true), new Pair("看这个", "xem nè", null, false))));

        when(suggestions.findById(runId))
                .thenReturn(Optional.of(new DubRuleSuggestion(runId, true, "[]", NOW)));
        assertThat(read(dub(), NOW)).isEqualTo(new WordingSuggestions.Suggestions(Status.FAILED, List.of()));
    }

    @Test
    void anotherMembersRunIsNotFound() {
        approvedTask(DRAFT, EDITED);
        WordingSuggestions service = new WordingSuggestions(runs, reviewTasks, rules, suggestions, llm, dub(),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> service.get(UUID.randomUUID(), runId))
                .isInstanceOf(NotFoundException.class);
    }
}
