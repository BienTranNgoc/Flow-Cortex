package com.flowcortex.chat.tools;

import com.flowcortex.chat.cards.Attachment;
import com.flowcortex.chat.cards.CardStore;
import com.flowcortex.chat.cards.CardStore.Expected;
import com.flowcortex.chat.cards.CardStore.ScriptAppend;
import com.flowcortex.chat.cards.ScriptCard;
import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.script.VideoScriptWriter;
import com.flowcortex.chat.script.VideoScriptWriter.Outcome;
import com.flowcortex.chat.turn.ChatEvents;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** {@code draft_video_script}: writes a script and puts its card in the thread. Nothing runs and nothing is spent. */
final class ScriptTool {

    /** The error code of a turn whose script could not be written. */
    static final String FAILURE = "video_script";
    private static final int MAX_REQUEST_CHARS = 4000;
    private static final Logger LOG = LoggerFactory.getLogger(ScriptTool.class);

    private final VideoScriptWriter writer;
    private final CardStore cards;
    private final ChatEvents events;
    private final JsonMapper json;

    ScriptTool(VideoScriptWriter writer, CardStore cards, ChatEvents events, JsonMapper json) {
        this.writer = writer;
        this.cards = cards;
        this.events = events;
        this.json = json;
    }

    ToolResult draft(ToolContext context, JsonNode args) {
        String request = args.path("request").asString("").strip();
        if (request.isEmpty()) {
            return result("error", "invalid-arguments", "Say in request what the video is about.");
        }
        try {
            JsonNode revise = args.path("revise");
            return draft(context, request.substring(0, Math.min(request.length(), MAX_REQUEST_CHARS)),
                    revise.isBoolean() && revise.booleanValue());
        } catch (RuntimeException e) {
            LOG.error("chat.tool outcome=error tool={}", ChatTools.DRAFT_VIDEO_SCRIPT, e);
            return failed(context);
        }
    }

    private ToolResult draft(ToolContext context, String request, boolean revise) {
        StoredMessage open = revise ? cards.openScript(context.conversationId()).orElse(null) : null;
        ScriptCard current = open == null ? null : ScriptCard.read(json, open.payload()).orElse(null);
        List<Attachment> photos = photos(current, context.attachments());
        context.turn().writing(true);
        Outcome outcome = writer.write(
                new VideoScriptWriter.Input(context.memberTexts(), request, photos, current), context.turn()::stopped);
        return switch (outcome) {
            case Outcome.Stopped _ -> stopped();
            case Outcome.Failed _ -> failed(context);
            case Outcome.TopicMissing _ -> {
                context.turn().writing(false);
                yield result("error", "topic_missing", "No card was made. Ask the member one short question: "
                        + "what should the video be about?");
            }
            case Outcome.Written written -> context.turn().stoppedNow() ? stopped()
                    : store(context, written.script().toCard(photos, current),
                            current == null ? null : new Expected(open.id(), current.revision()));
        };
    }

    private ToolResult store(ToolContext context, ScriptCard card, Expected expected) {
        ScriptAppend appended = cards.appendScript(context.ownerId(), context.conversationId(),
                context.turn().answerId(), json.writeValueAsString(card), expected);
        return switch (appended.outcome()) {
            case STORED -> {
                appended.folded().forEach(id -> announce(context.conversationId(), id));
                announce(context.conversationId(), appended.card().id());
                ObjectNode shown = json.createObjectNode();
                shown.put("proposed", true);
                shown.put("message", "A script card is now shown to the member, who can read and edit it. Nothing "
                        + "has run and no credits were spent.");
                yield new ToolResult(shown.toString(), true);
            }
            case CHANGED -> {
                context.turn().writing(false);
                yield result("error", "script_changed", "The member changed the card while the new version was "
                        + "being written, so nothing was stored. Ask them to say the change again.");
            }
            case ENDED, GONE -> stopped();
        };
    }

    /**
     * The card's own photos, then the ones attached since, as many as a card holds. A full card gives up photos no
     * scene uses, the oldest first; at most 6 scenes use one, so there is room for new ones.
     */
    private static List<Attachment> photos(ScriptCard current, List<Attachment> attached) {
        List<Attachment> photos = new ArrayList<>(current == null ? List.of() : current.photos());
        for (Attachment photo : attached) {
            if (photos.stream().noneMatch(held -> held.uploadId().equals(photo.uploadId()))) {
                photos.add(photo);
            }
        }
        if (current != null) {
            for (Attachment held : current.photos()) {
                if (photos.size() > ScriptCard.MAX_PHOTOS && current.scenes().stream()
                        .noneMatch(scene -> held.uploadId().equals(scene.uploadId()))) {
                    photos.remove(held);
                }
            }
        }
        return List.copyOf(photos.subList(0, Math.min(photos.size(), ScriptCard.MAX_PHOTOS)));
    }

    private ToolResult failed(ToolContext context) {
        // A stop that arrived while the call was failing ends the turn as stopped, not as failed.
        if (context.turn().stoppedNow()) {
            return stopped();
        }
        return new ToolResult(result("error", FAILURE, "The script could not be written.").json(), false,
                ToolResult.Ending.DRAFT_FAILED);
    }

    private ToolResult stopped() {
        return new ToolResult(result("error", "stopped", "The turn was stopped.").json(), false,
                ToolResult.Ending.STOPPED);
    }

    private ToolResult result(String field, String code, String message) {
        ObjectNode result = json.createObjectNode();
        result.put(field, code);
        result.put("message", message);
        return new ToolResult(result.toString(), false);
    }

    private void announce(UUID conversationId, UUID messageId) {
        try {
            events.updated(conversationId, messageId);
        } catch (RuntimeException e) {
            LOG.warn("chat.card outcome=publish_failed", e);
        }
    }
}
