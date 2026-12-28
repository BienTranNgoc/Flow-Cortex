package com.flowcortex.chat.cards;

import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.turn.ChatEvents;
import com.flowcortex.chat.web.ChatProblemException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.ComposedVideos;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** What the member does to a script card: saves their edits, prices it, sets it aside and brings it back. */
@Service("chatScriptCardService")
public class ScriptCardService {

    private static final int MAX_SCENE_ID_CHARS = 64;
    private static final Logger LOG = LoggerFactory.getLogger(ScriptCardService.class);

    private final CardStore cards;
    private final ComposedVideos composedVideos;
    private final ChatEvents events;
    private final JsonMapper json;
    private final TransactionTemplate transactions;

    ScriptCardService(CardStore cards, ComposedVideos composedVideos, ChatEvents events, JsonMapper json,
            PlatformTransactionManager transactionManager) {
        this.cards = cards;
        this.composedVideos = composedVideos;
        this.events = events;
        this.json = json;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** The fields a save replaces, as the client sent them; {@code revision} is the one it last read. */
    public record Save(Integer revision, String title, String audio, List<Attachment> photos,
            List<ScriptCard.Scene> scenes) {
    }

    /**
     * Stores the member's draft, unfinished or not.
     * @throws ChatProblemException 404 for a card that is not the member's, 400 {@code chat-card-invalid} outside a
     *         hard limit, 409 {@code chat-card-changed} for a stale revision or a card that is not open
     */
    public StoredMessage save(UUID ownerId, UUID conversationId, UUID messageId, Save save) {
        ScriptCard card = script(require(ownerId, conversationId, messageId));
        ScriptCard next = merged(card, checked(save));
        if (!CardStore.PENDING.equals(card.state()) || card.revision() != save.revision()
                || cards.saveScript(messageId, save.revision(), json.writeValueAsString(next)) == 0) {
            throw ChatProblemException.cardChanged();
        }
        return require(ownerId, conversationId, messageId);
    }

    /**
     * What a run of the card costs now, step by step. Stores and charges nothing.
     * @throws ChatProblemException 404 for a card that is not the member's, 400 {@code chat-card-invalid} without a
     *         revision, for a script that cannot run yet or while a step has no price, 409
     *         {@code chat-card-changed} for a stale revision or a card that is not open
     */
    public WorkflowEstimateView price(UUID ownerId, UUID conversationId, UUID messageId, Integer revision) {
        ScriptCard card = script(require(ownerId, conversationId, messageId));
        if (revision == null) {
            throw ChatProblemException.cardInvalid(
                    Map.of("revision", new LocalizedMessage("chat.card.field.invalid")));
        }
        boolean startable = CardStore.PENDING.equals(card.state()) || CardStore.STARTING.equals(card.state());
        if (!startable || card.revision() != revision) {
            throw ChatProblemException.cardChanged();
        }
        return ScriptPlan.priced(composedVideos.quote(ownerId, ScriptPlan.of(card)));
    }

    /**
     * Sets a card aside, or brings it back and folds the card that is open then. Repeating either changes nothing.
     * @throws ChatProblemException 404 for a card that is not the member's, 409 {@code chat-card-changed} for a
     *         replaced card or one that is starting or started
     */
    public StoredMessage park(UUID ownerId, UUID conversationId, UUID messageId, boolean parked) {
        require(ownerId, conversationId, messageId);
        List<UUID> changed = transactions.execute(status -> {
            cards.lockConversation(conversationId);
            ScriptCard card = script(require(ownerId, conversationId, messageId));
            String wanted = parked ? CardStore.PARKED : CardStore.PENDING;
            if (List.of(CardStore.REPLACED, CardStore.STARTING, CardStore.STARTED).contains(card.state())) {
                throw ChatProblemException.cardChanged();
            }
            if (wanted.equals(card.state())) {
                return List.<UUID>of();
            }
            List<UUID> ids = new ArrayList<>(parked ? List.of() : cards.foldOpenScripts(conversationId, messageId));
            if (cards.moveScript(messageId, card.state(), wanted) == 0) {
                throw ChatProblemException.cardChanged();
            }
            ids.add(messageId);
            return ids;
        });
        changed.forEach(id -> announce(conversationId, id));
        return require(ownerId, conversationId, messageId);
    }

    private StoredMessage require(UUID ownerId, UUID conversationId, UUID messageId) {
        if (!cards.conversationOwned(ownerId, conversationId)) {
            throw ChatProblemException.conversationNotFound();
        }
        return cards.card(conversationId, messageId).orElseThrow(ChatProblemException::messageNotFound);
    }

    private ScriptCard script(StoredMessage message) {
        return ScriptCard.read(json, message.payload()).orElseThrow(ChatProblemException::messageNotFound);
    }

    /** The save with blanks for absent texts, or 400 naming every field outside a hard limit. */
    private static Save checked(Save save) {
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        if (save.revision() == null) {
            errors.put("revision", new LocalizedMessage("chat.card.field.invalid"));
        }
        String title = save.title() == null ? "" : save.title();
        if (title.length() > ScriptCard.MAX_TITLE_CHARS || hasNul(title)) {
            errors.put("title", new LocalizedMessage("chat.card.script.title.invalid", ScriptCard.MAX_TITLE_CHARS));
        }
        if (!List.of(ScriptCard.VOICE_FEMALE, ScriptCard.VOICE_MALE, ScriptCard.SILENT)
                .contains(Objects.requireNonNullElse(save.audio(), ""))) {
            errors.put("audio", new LocalizedMessage("chat.card.field.invalid"));
        }
        List<Attachment> photos = Attachments.clean(save.photos(), 0, ScriptCard.MAX_PHOTOS).orElse(null);
        if (photos == null || photos.stream().anyMatch(photo -> hasNul(photo.fileName()))) {
            errors.put("photos", new LocalizedMessage("chat.card.script.photos.invalid", ScriptCard.MAX_PHOTOS));
        }
        List<ScriptCard.Scene> scenes = scenes(save.scenes(), photos, errors);
        if (!errors.isEmpty()) {
            throw ChatProblemException.cardInvalid(errors);
        }
        return new Save(save.revision(), title, save.audio(), photos, scenes);
    }

    private static List<ScriptCard.Scene> scenes(List<ScriptCard.Scene> given, List<Attachment> photos,
            Map<String, LocalizedMessage> errors) {
        List<ScriptCard.Scene> scenes = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        if (given == null || given.isEmpty() || given.size() > ScriptCard.MAX_SCENES) {
            errors.put("scenes", new LocalizedMessage("chat.card.script.scenes.invalid", ScriptCard.MAX_SCENES));
            return scenes;
        }
        for (ScriptCard.Scene scene : given) {
            if (scene == null || scene.id() == null || scene.id().isBlank() || hasNul(scene.id())
                    || scene.id().length() > MAX_SCENE_ID_CHARS || !ids.add(scene.id())
                    || !(ScriptCard.SOURCE_PHOTO.equals(scene.source())
                            || ScriptCard.SOURCE_AI.equals(scene.source()))) {
                errors.put("scenes", new LocalizedMessage("chat.card.script.scenes.invalid", ScriptCard.MAX_SCENES));
                continue;
            }
            String narration = scene.narration() == null ? "" : scene.narration();
            String picture = scene.picture() == null ? "" : scene.picture();
            if (narration.length() > ScriptCard.MAX_TEXT_CHARS || picture.length() > ScriptCard.MAX_TEXT_CHARS
                    || hasNul(narration) || hasNul(picture)) {
                errors.put("scenes", new LocalizedMessage("chat.card.script.text.invalid", ScriptCard.MAX_TEXT_CHARS));
            }
            if (scene.uploadId() != null && photos != null
                    && photos.stream().noneMatch(photo -> photo.uploadId().equals(scene.uploadId()))) {
                errors.put("scenes", new LocalizedMessage("chat.card.script.photo.invalid"));
            }
            scenes.add(new ScriptCard.Scene(scene.id(), narration, scene.source(), scene.uploadId(), picture));
        }
        return scenes;
    }

    /** The database stores no NUL character in a JSON value. */
    private static boolean hasNul(String text) {
        return text.indexOf('\0') >= 0;
    }

    /** Every assumption stays stored, so words that come back (an undone deletion) bring their warning back. */
    private static ScriptCard merged(ScriptCard card, Save save) {
        return new ScriptCard(card.type(), card.state(), card.version(), card.revision() + 1, save.title(),
                card.titleByAssistant() && save.title().equals(card.title()), save.audio(),
                card.audioByAssistant() && save.audio().equals(card.audio()), save.photos(), save.scenes(),
                card.assumptions(), card.notes());
    }

    private void announce(UUID conversationId, UUID messageId) {
        try {
            events.updated(conversationId, messageId);
        } catch (RuntimeException e) {
            LOG.warn("chat.card outcome=publish_failed", e);
        }
    }
}
