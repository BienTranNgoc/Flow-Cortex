package com.flowcortex.chat.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.cards.Attachment;
import com.flowcortex.chat.cards.CardStore;
import com.flowcortex.chat.cards.CardStore.Expected;
import com.flowcortex.chat.cards.CardStore.ScriptAppend;
import com.flowcortex.chat.cards.CardStore.ScriptOutcome;
import com.flowcortex.chat.cards.ScriptCard;
import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.script.VideoScript;
import com.flowcortex.chat.script.VideoScriptWriter;
import com.flowcortex.chat.turn.ChatEvents;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class ScriptToolTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ARGS = "{\"request\":\"a cafe video\"}";

    private final VideoScriptWriter writer = mock(VideoScriptWriter.class);
    private final CardStore cards = mock(CardStore.class);
    private final ChatEvents events = mock(ChatEvents.class);
    private final ScriptTool tool = new ScriptTool(writer, cards, events, JSON);
    private final Turn turn = new Turn();
    private final ToolContext context = new ToolContext(UUID.randomUUID(), UUID.randomUUID(), List.of(),
            List.of("làm video quán cà phê"), turn);

    private static final class Turn implements ToolContext.ScriptTurn {

        private final UUID answer = UUID.randomUUID();
        private final List<Boolean> writing = new ArrayList<>();
        private boolean stopped;

        @Override
        public UUID answerId() {
            return answer;
        }

        @Override
        public boolean stopped() {
            return stopped;
        }

        @Override
        public boolean stoppedNow() {
            return stopped;
        }

        @Override
        public void writing(boolean active) {
            writing.add(active);
        }
    }

    private static VideoScript script() {
        return new VideoScript("Quán", "VOICE_FEMALE", false, 0, List.of(),
                List.of(new VideoScript.Scene("Mở cửa", 0, "a cafe")), List.of());
    }

    private ToolResult draft(String args) {
        return tool.draft(context, JSON.readTree(args));
    }

    private void writes(VideoScriptWriter.Outcome outcome) {
        when(writer.write(any(), any())).thenReturn(outcome);
    }

    private static StoredMessage message(UUID id, String payload) {
        return new StoredMessage(id, 3, "assistant", "card", null, payload, "done", Instant.EPOCH);
    }

    private void stores(ScriptOutcome outcome, StoredMessage card, List<UUID> folded) {
        when(cards.appendScript(any(), any(), any(), any(), any()))
                .thenReturn(new ScriptAppend(outcome, card, folded));
    }

    @Test
    void aDraftStoresOneCardAndAnnouncesItAndTheFoldedOne() {
        UUID stored = UUID.randomUUID();
        UUID folded = UUID.randomUUID();
        writes(new VideoScriptWriter.Outcome.Written(script()));
        stores(ScriptOutcome.STORED, message(stored, "{}"), List.of(folded));

        ToolResult result = draft(ARGS);

        assertThat(result.cardProposed()).isTrue();
        assertThat(turn.writing).containsExactly(true);
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(cards).appendScript(eq(context.ownerId()), eq(context.conversationId()), eq(turn.answer),
                payload.capture(), isNull());
        ScriptCard card = ScriptCard.read(JSON, payload.getValue()).orElseThrow();
        assertThat(card.state()).isEqualTo("pending");
        assertThat(card.revision()).isZero();
        verify(events).updated(context.conversationId(), folded);
        verify(events).updated(context.conversationId(), stored);
        verify(cards, never()).openScript(any());
    }

    @Test
    void aMissingTopicStoresNoCardAndClearsTheWritingLine() {
        writes(new VideoScriptWriter.Outcome.TopicMissing());

        ToolResult result = draft(ARGS);

        assertThat(result.cardProposed()).isFalse();
        assertThat(result.ending()).isEqualTo(ToolResult.Ending.NONE);
        assertThat(result.json()).contains("topic_missing");
        assertThat(turn.writing).containsExactly(true, false);
        verifyNoInteractions(cards);
    }

    @Test
    void aRevisionIsWrittenFromTheMembersEditsAndRefusedWhenTheCardChanged() {
        UUID open = UUID.randomUUID();
        ScriptCard edited = new ScriptCard(ScriptCard.TYPE, "pending", 1, 4, "Tên của mình", false, "VOICE_MALE",
                false, List.of(), List.of(new ScriptCard.Scene("s1", "Lời mình sửa", "ai", null, "a cafe")),
                List.of(), List.of());
        when(cards.openScript(context.conversationId()))
                .thenReturn(Optional.of(message(open, JSON.writeValueAsString(edited))));
        writes(new VideoScriptWriter.Outcome.Written(script()));
        stores(ScriptOutcome.CHANGED, null, List.of());

        ToolResult result = draft("{\"request\":\"đổi cảnh 2\",\"revise\":true}");

        assertThat(result.json()).contains("script_changed");
        assertThat(result.cardProposed()).isFalse();
        ArgumentCaptor<VideoScriptWriter.Input> input = ArgumentCaptor.forClass(VideoScriptWriter.Input.class);
        verify(writer).write(input.capture(), any());
        assertThat(input.getValue().current()).isEqualTo(edited);
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(cards).appendScript(any(), any(), any(), payload.capture(), eq(new Expected(open, 4)));
        assertThat(ScriptCard.read(JSON, payload.getValue()).orElseThrow().version()).isEqualTo(2);
        verifyNoInteractions(events);
    }

    @Test
    void aFullCardMakesRoomForNewPhotosAndKeepsTheOnesItsScenesUse() {
        List<Attachment> held = IntStream.range(0, 10)
                .mapToObj(i -> new Attachment(UUID.randomUUID(), i + ".png")).toList();
        ScriptCard full = new ScriptCard(ScriptCard.TYPE, "pending", 1, 0, "Quán", true, "NONE", true, held,
                List.of(new ScriptCard.Scene("s1", "", "photo", held.getFirst().uploadId(), "")), List.of(),
                List.of());
        when(cards.openScript(any())).thenReturn(Optional.of(message(UUID.randomUUID(),
                JSON.writeValueAsString(full))));
        writes(new VideoScriptWriter.Outcome.Failed());
        Attachment added = new Attachment(UUID.randomUUID(), "new.png");

        tool.draft(new ToolContext(context.ownerId(), context.conversationId(), List.of(added),
                context.memberTexts(), turn), JSON.readTree("{\"request\":\"dùng ảnh mới\",\"revise\":true}"));

        ArgumentCaptor<VideoScriptWriter.Input> input = ArgumentCaptor.forClass(VideoScriptWriter.Input.class);
        verify(writer).write(input.capture(), any());
        assertThat(input.getValue().photos()).hasSize(10).contains(held.getFirst(), added)
                .doesNotContain(held.get(1));
    }

    @Test
    void aFailedDraftEndsTheTurnAndAStopStoresNothing() {
        writes(new VideoScriptWriter.Outcome.Failed());
        assertThat(draft(ARGS).ending()).isEqualTo(ToolResult.Ending.DRAFT_FAILED);

        writes(new VideoScriptWriter.Outcome.Stopped());
        assertThat(draft(ARGS).ending()).isEqualTo(ToolResult.Ending.STOPPED);

        // Stopped after the script was written, before the card.
        writes(new VideoScriptWriter.Outcome.Written(script()));
        turn.stopped = true;
        assertThat(draft(ARGS).ending()).isEqualTo(ToolResult.Ending.STOPPED);
        verifyNoInteractions(cards);
    }

    @Test
    void aCardRefusedBecauseTheAnswerEndedIsAStop() {
        writes(new VideoScriptWriter.Outcome.Written(script()));
        stores(ScriptOutcome.ENDED, null, List.of());

        assertThat(draft(ARGS).ending()).isEqualTo(ToolResult.Ending.STOPPED);
        verifyNoInteractions(events);
    }

    @Test
    void whileNotAvailableTheToolIsNeitherDeclaredNorRun() {
        ToolRegistry registry = new ToolRegistry(ChatToolsConfig.catalogue());
        boolean[] on = {false};
        SurfaceProfiles profiles = new SurfaceProfiles(registry, ChatToolsConfig.catalogueProfiles(),
                name -> !ChatTools.DRAFT_VIDEO_SCRIPT.equals(name) || on[0]);
        SurfaceProfiles before = new SurfaceProfiles(new ToolRegistry(ChatToolsConfig.builtIn()),
                ChatToolsConfig.builtInProfiles());
        ToolDecider decider = new ToolDecider(registry, profiles);
        ChatSurface surface = ChatSurface.MEMBER_CHAT;

        assertThat(profiles.declarations(surface)).isEqualTo(before.declarations(surface));
        assertThat(decider.decide(surface, ChatTools.DRAFT_VIDEO_SCRIPT, ARGS, false, 0))
                .isEqualTo(new ToolDecision.Refuse(ToolDecision.RefuseReason.NOT_ALLOWED));

        on[0] = true;
        assertThat(profiles.declarations(surface)).extracting("name").last()
                .isEqualTo(ChatTools.DRAFT_VIDEO_SCRIPT);
        assertThat(decider.decide(surface, ChatTools.DRAFT_VIDEO_SCRIPT, ARGS, false, 0))
                .isEqualTo(new ToolDecision.Pause());
    }
}
