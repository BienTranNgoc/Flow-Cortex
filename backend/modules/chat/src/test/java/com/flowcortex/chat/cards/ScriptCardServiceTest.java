package com.flowcortex.chat.cards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.turn.ChatEvents;
import com.flowcortex.chat.web.ChatProblemException;
import com.flowcortex.workflow.api.ComposedVideos;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

class ScriptCardServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID PHOTO = UUID.randomUUID();

    private final CardStore cards = mock(CardStore.class);
    private final ChatEvents events = mock(ChatEvents.class);
    private final ComposedVideos videos = mock(ComposedVideos.class);
    private final ScriptCardService service = new ScriptCardService(cards, videos, events, JSON,
            mock(PlatformTransactionManager.class));

    private final UUID owner = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final UUID messageId = UUID.randomUUID();

    private static ScriptCard card(String state) {
        return new ScriptCard(ScriptCard.TYPE, state, 1, 2, "Quán", true, "VOICE_FEMALE", true,
                List.of(new Attachment(PHOTO, "a.png")),
                List.of(new ScriptCard.Scene("s1", "Mở từ 6 giờ", "ai", null, "a cafe"),
                        new ScriptCard.Scene("s2", "Có mái hiên", "photo", PHOTO, "")),
                List.of(new ScriptCard.Assumption("s1", "needs check", "6"),
                        new ScriptCard.Assumption("s2", "Có mái hiên", "mái hiên")),
                List.of(new ScriptCard.Note("music", null)));
    }

    @BeforeEach
    void anOpenCard() {
        when(cards.conversationOwned(owner, conversation)).thenReturn(true);
        holds("pending");
    }

    @Test
    void thePriceIsTheQuoteOfTheStoredCardAndItsRefusalsQuoteNothing() {
        WorkflowEstimateView quote = new WorkflowEstimateView(7, List.of(
                new WorkflowEstimateView.Line(UUID.randomUUID(), 1, "still", 7)));
        when(videos.quote(owner, ScriptPlan.of(card("pending")))).thenReturn(quote);
        assertThat(service.price(owner, conversation, messageId, 2)).isEqualTo(quote);

        assertThatThrownBy(() -> service.price(owner, conversation, messageId, null))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        e -> assertThat(e.fieldErrors()).containsOnlyKeys("revision"));
        assertConflict(() -> service.price(owner, conversation, messageId, 1));
        for (String state : List.of("parked", "replaced", "started")) {
            holds(state);
            assertConflict(() -> service.price(owner, conversation, messageId, 2));
        }
        assertThatThrownBy(() -> service.price(UUID.randomUUID(), conversation, messageId, 2))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        e -> assertThat(e.code()).isEqualTo("chat-conversation-not-found"));
        verify(videos).quote(any(), any());
    }

    @Test
    void aQuoteWithAnUnpricedStepAnswersNoTotal() {
        when(videos.quote(any(), any())).thenReturn(new WorkflowEstimateView(7, List.of(
                new WorkflowEstimateView.Line(UUID.randomUUID(), 1, "still", 7),
                new WorkflowEstimateView.Line(UUID.randomUUID(), 2, "concat_video", null))));

        assertThatThrownBy(() -> service.price(owner, conversation, messageId, 2))
                .isInstanceOfSatisfying(ChatProblemException.class, e -> {
                    assertThat(e.code()).isEqualTo("chat-card-invalid");
                    assertThat(e.fieldErrors()).containsOnlyKeys("card");
                });
    }

    @Test
    void aStartingOrStartedCardIsNeitherSetAsideNorBroughtBackNorSaved() {
        for (String state : List.of("starting", "started")) {
            holds(state);
            assertConflict(() -> service.park(owner, conversation, messageId, true));
            assertConflict(() -> service.park(owner, conversation, messageId, false));
            assertConflict(() -> service.save(owner, conversation, messageId,
                    save(2, "t", List.of(scene("s1", "a")))));
        }
        verify(cards, never()).moveScript(any(), anyString(), anyString());
        verify(cards, never()).foldOpenScripts(any(), any());
    }

    private void holds(String state) {
        when(cards.card(conversation, messageId)).thenReturn(Optional.of(new StoredMessage(messageId, 2, "assistant",
                "card", null, JSON.writeValueAsString(card(state)), "done", Instant.EPOCH)));
    }

    private static ScriptCardService.Save save(Integer revision, String title, List<ScriptCard.Scene> scenes) {
        return new ScriptCardService.Save(revision, title, "VOICE_FEMALE", List.of(new Attachment(PHOTO, "a.png")),
                scenes);
    }

    private static ScriptCard.Scene scene(String id, String narration) {
        return new ScriptCard.Scene(id, narration, "ai", null, "a cafe");
    }

    private ScriptCard saved(ScriptCardService.Save save) {
        when(cards.saveScript(eq(messageId), eq(2), anyString())).thenReturn(1);
        service.save(owner, conversation, messageId, save);
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(cards).saveScript(eq(messageId), eq(2), json.capture());
        return ScriptCard.read(JSON, json.getValue()).orElseThrow();
    }

    private void refused(ScriptCardService.Save save, String field) {
        assertThatThrownBy(() -> service.save(owner, conversation, messageId, save))
                .isInstanceOfSatisfying(ChatProblemException.class, e -> {
                    assertThat(e.code()).isEqualTo("chat-card-invalid");
                    assertThat(e.fieldErrors()).containsKey(field);
                });
    }

    @Test
    void aSaveReplacesTheFieldsCountsTheRevisionAndKeepsEveryAssumption() {
        ScriptCard next = saved(save(2, "Tên mới", List.of(scene("s1", "Mở sớm"),
                new ScriptCard.Scene("s2", "Có mái hiên", "photo", PHOTO, ""))));

        assertThat(next.revision()).isEqualTo(3);
        assertThat(next.title()).isEqualTo("Tên mới");
        assertThat(next.titleByAssistant()).isFalse();
        assertThat(next.audioByAssistant()).isTrue();
        assertThat(next.state()).isEqualTo("pending");
        assertThat(next.assumptions()).extracting(ScriptCard.Assumption::quote).containsExactly("6", "mái hiên");
        assertThat(next.notes()).containsExactly(new ScriptCard.Note("music", null));
    }

    @Test
    void anUnfinishedDraftIsAccepted() {
        ScriptCard next = saved(save(2, "", List.of(new ScriptCard.Scene("s1", null, "ai", null, null),
                new ScriptCard.Scene("s2", "", "photo", null, ""))));

        assertThat(next.scenes()).hasSize(2);
        assertThat(next.scenes().getFirst().narration()).isEmpty();
    }

    @Test
    void theHardLimitsNameTheirField() {
        List<ScriptCard.Scene> one = List.of(scene("s1", "a"));
        List<ScriptCard.Scene> seven = IntStream.range(0, 7).mapToObj(i -> scene("s" + i, "a")).toList();
        refused(save(null, "t", one), "revision");
        refused(save(2, "t".repeat(121), one), "title");
        refused(save(2, "t", List.of()), "scenes");
        refused(save(2, "t", null), "scenes");
        refused(save(2, "t", seven), "scenes");
        refused(save(2, "t", List.of(scene("s1", "a"), scene("s1", "b"))), "scenes");
        refused(save(2, "t", List.of(scene(" ", "a"))), "scenes");
        refused(save(2, "t", List.of(scene("s1", "a".repeat(2001)))), "scenes");
        refused(save(2, "t", List.of(scene("s1", "a\0"))), "scenes");
        refused(save(2, "t", List.of(new ScriptCard.Scene("s1", "a", "ai", null, "p".repeat(2001)))), "scenes");
        refused(save(2, "t", List.of(new ScriptCard.Scene("s1", "a", "video", null, ""))), "scenes");
        refused(save(2, "t", List.of(new ScriptCard.Scene("s1", "a", "photo", UUID.randomUUID(), ""))), "scenes");
        refused(new ScriptCardService.Save(2, "t", "ROBOT", List.of(), one), "audio");
        List<Attachment> eleven = new ArrayList<>();
        IntStream.range(0, 11).forEach(i -> eleven.add(new Attachment(UUID.randomUUID(), "p.png")));
        refused(new ScriptCardService.Save(2, "t", "NONE", eleven, one), "photos");
        verify(cards, never()).saveScript(any(), anyInt(), anyString());
    }

    private void assertConflict(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ChatProblemException.class,
                e -> assertThat(e.code()).isEqualTo("chat-card-changed"));
    }

    @Test
    void aStaleRevisionACardThatIsNotOpenAndALostRaceAreConflicts() {
        List<ScriptCard.Scene> one = List.of(scene("s1", "a"));
        assertConflict(() -> service.save(owner, conversation, messageId, save(1, "t", one)));
        verify(cards, never()).saveScript(any(), anyInt(), anyString());
        // The conditional update changes nothing when the card moved between the read and the write.
        assertConflict(() -> service.save(owner, conversation, messageId, save(2, "t", one)));
        holds("parked");
        assertConflict(() -> service.save(owner, conversation, messageId, save(2, "t", one)));
    }

    @Test
    void anotherMembersConversationAndACardThatIsNoScriptAreNotFound() {
        UUID stranger = UUID.randomUUID();
        List<ScriptCard.Scene> one = List.of(scene("s1", "a"));
        assertThatThrownBy(() -> service.save(stranger, conversation, messageId, save(2, "t", one)))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        e -> assertThat(e.code()).isEqualTo("chat-conversation-not-found"));
        assertThatThrownBy(() -> service.park(stranger, conversation, messageId, true))
                .isInstanceOf(ChatProblemException.class);
        when(cards.card(conversation, messageId)).thenReturn(Optional.of(new StoredMessage(messageId, 2, "assistant",
                "card", null, "{\"type\":\"run\",\"state\":\"pending\"}", "done", Instant.EPOCH)));
        assertThatThrownBy(() -> service.park(owner, conversation, messageId, true))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        e -> assertThat(e.code()).isEqualTo("chat-message-not-found"));
        verify(cards, never()).moveScript(any(), anyString(), anyString());
    }

    @Test
    void parkingIsIdempotentBringingBackFoldsTheOpenCardAndAReplacedOneRefuses() {
        UUID open = UUID.randomUUID();
        holds("parked");
        service.park(owner, conversation, messageId, true);
        verify(cards, never()).moveScript(any(), anyString(), anyString());

        when(cards.foldOpenScripts(conversation, messageId)).thenReturn(List.of(open));
        when(cards.moveScript(messageId, "parked", "pending")).thenReturn(1);
        service.park(owner, conversation, messageId, false);
        verify(events).updated(conversation, open);
        verify(events).updated(conversation, messageId);

        holds("replaced");
        assertConflict(() -> service.park(owner, conversation, messageId, false));
        assertConflict(() -> service.park(owner, conversation, messageId, true));
    }
}
