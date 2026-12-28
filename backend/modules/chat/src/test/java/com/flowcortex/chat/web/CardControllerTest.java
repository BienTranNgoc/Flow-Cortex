package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.cards.Attachment;
import com.flowcortex.chat.cards.CardService;
import com.flowcortex.chat.cards.CardService.Confirmation;
import com.flowcortex.chat.cards.CardService.Edits;
import com.flowcortex.chat.cards.ProductFields;
import com.flowcortex.chat.cards.ScriptCard;
import com.flowcortex.chat.cards.ScriptCardService;
import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.web.CardController.AdVideoEdit;
import com.flowcortex.chat.web.CardController.ConfirmRequest;
import com.flowcortex.chat.web.CardController.ConfirmedView;
import com.flowcortex.chat.web.CardController.ParkedRequest;
import com.flowcortex.chat.web.CardController.ScriptPriceRequest;
import com.flowcortex.chat.web.CardController.ScriptPriceStep;
import com.flowcortex.chat.web.CardController.ScriptPriceView;
import com.flowcortex.chat.web.CardController.ScriptSaveRequest;
import com.flowcortex.chat.web.CardController.ScriptSceneEdit;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.json.JsonMapper;

class CardControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final CardService cards = mock(CardService.class);
    private final ChatCaller caller = mock(ChatCaller.class);
    private final MessageViews views = new MessageViews(JsonMapper.builder().build());
    private final ScriptCardService scripts = mock(ScriptCardService.class);
    private final CardController controller = new CardController(cards, scripts, caller, views);

    private final UUID owner = UUID.randomUUID();
    private final UUID convId = UUID.randomUUID();
    private final UUID msgId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @BeforeEach
    void setUp() {
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(owner);
        when(caller.require(jwt)).thenReturn(user);
    }

    @Test
    void theScriptRoutesPassTheMemberAndTheBodyOn() {
        StoredMessage stored = new StoredMessage(msgId, 2, "assistant", "card", null, "{\"type\":\"video_script\"}",
                "done", NOW);
        UUID photo = UUID.randomUUID();
        List<Attachment> photos = List.of(new Attachment(photo, "p.png"));
        ScriptCardService.Save save = new ScriptCardService.Save(3, "T", "NONE", photos,
                List.of(new ScriptCard.Scene("s1", "", "photo", photo, "")));
        when(scripts.save(owner, convId, msgId, save)).thenReturn(stored);
        when(scripts.park(owner, convId, msgId, true)).thenReturn(stored);

        assertThat(controller.saveScript(jwt, convId, msgId, new ScriptSaveRequest(3, "T", "NONE", photos,
                List.of(new ScriptSceneEdit("s1", "", "photo", photo, "")))).id()).isEqualTo(msgId);
        assertThat(controller.park(jwt, convId, msgId, new ParkedRequest(true)).id()).isEqualTo(msgId);
        assertThatThrownBy(() -> controller.park(jwt, convId, msgId, new ParkedRequest(null)))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        e -> assertThat(e.fieldErrors()).containsOnlyKeys("parked"));
    }

    @Test
    void thePriceRouteAnswersTheRevisionTheTotalAndEachStep() {
        when(scripts.price(owner, convId, msgId, 3)).thenReturn(new WorkflowEstimateView(12, List.of(
                new WorkflowEstimateView.Line(UUID.randomUUID(), 1, "still", 5),
                new WorkflowEstimateView.Line(UUID.randomUUID(), 2, "concat_video", 7))));

        assertThat(controller.priceScript(jwt, convId, msgId, new ScriptPriceRequest(3))).isEqualTo(
                new ScriptPriceView(3, 12, List.of(new ScriptPriceStep(1, "still", 5L),
                        new ScriptPriceStep(2, "concat_video", 7L))));
    }

    @Test
    void confirmHandlesNullBodyAndFullBodyWithEdits() {
        StoredMessage stored = new StoredMessage(msgId, 2, "assistant", "card", null, "{\"state\":\"started\"}",
                "done", NOW);
        when(cards.confirm(eq(owner), eq(convId), eq(msgId), org.mockito.ArgumentMatchers.any(Edits.class)))
                .thenReturn(new Confirmation(runId, stored));

        ConfirmedView empty = controller.confirm(jwt, convId, msgId, null);
        assertThat(empty.runId()).isEqualTo(runId);
        assertThat(empty.card().id()).isEqualTo(msgId);

        Attachment att = new Attachment(UUID.randomUUID(), "p.png");
        ConfirmRequest req = new ConfirmRequest(true,
                new AdVideoEdit("Prod", "Desc", "Buy", "100k", "10%"), List.of(att), 4, 25L);
        ConfirmedView full = controller.confirm(jwt, convId, msgId, req);
        assertThat(full.runId()).isEqualTo(runId);

        ArgumentCaptor<Edits> edits = ArgumentCaptor.forClass(Edits.class);
        verify(cards, org.mockito.Mockito.times(2)).confirm(eq(owner), eq(convId), eq(msgId), edits.capture());
        assertThat(edits.getAllValues().getFirst()).isEqualTo(new Edits(false, null, null, null, null));
        assertThat(edits.getAllValues().getLast()).isEqualTo(new Edits(true,
                new ProductFields("Prod", "Desc", "Buy", "100k", "10%"), List.of(att), 4, 25L));
    }
}
