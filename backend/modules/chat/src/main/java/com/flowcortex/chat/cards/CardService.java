package com.flowcortex.chat.cards;

import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.turn.ChatEvents;
import com.flowcortex.chat.web.ChatProblemException;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.AdVideoDraft;
import com.flowcortex.workflow.api.AdVideoRuns;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import com.flowcortex.workflow.api.ComposedVideos;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.api.WorkflowEstimates;
import com.flowcortex.workflow.api.WorkflowRunService;
import jakarta.validation.ConstraintViolationException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Confirms a card: starts its run as the member, outside any database transaction, under the idempotency key
 * {@code chat-card:<messageId>}, then records the run on the card and in the thread in one short transaction.
 * A second confirm, even a concurrent one, gets the same run and appends nothing.
 */
@Service("chatCardService")
public class CardService {

    static final int MAX_IMAGES = 10;
    static final String ASPECT_RATIO = "9:16";
    static final String KEY_PREFIX = "chat-card:";

    /** The media module's refusal for an upload that is gone or belongs to another member. */
    private static final String UPLOAD_GONE = "upload.again";
    /** The composed video start's refusal of a total that is not the current price. */
    private static final String PRICE_CHANGED = "COMPOSED_VIDEO_PRICE_CHANGED";
    private static final Logger LOG = LoggerFactory.getLogger(CardService.class);
    private static final TypeReference<Map<String, Object>> VALUES = new TypeReference<>() { };

    private final CardStore cards;
    private final WorkflowRunService runs;
    private final AdVideoRuns adVideoRuns;
    private final ComposedVideos composedVideos;
    private final WorkflowEstimates estimates;
    private final ChatEvents events;
    private final JsonMapper json;
    private final Clock clock;
    private final TransactionTemplate transactions;

    CardService(CardStore cards, WorkflowRunService runs, AdVideoRuns adVideoRuns, ComposedVideos composedVideos,
            WorkflowEstimates estimates, ChatEvents events, JsonMapper json, Clock clock,
            PlatformTransactionManager transactionManager) {
        this.cards = cards;
        this.runs = runs;
        this.adVideoRuns = adVideoRuns;
        this.composedVideos = composedVideos;
        this.estimates = estimates;
        this.events = events;
        this.json = json;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * What the member changed before confirming. {@code adVideo} replaces all five product fields when
     * present; {@code attachments} replaces the card's images when present (a text card ignores them).
     * Only a script card reads {@code revision}, the one the member saw, and {@code agreedCredits}, the total they
     * agreed to; it needs both and takes no other edit here.
     */
    public record Edits(boolean acknowledgeCost, ProductFields adVideo, List<Attachment> attachments,
            Integer revision, Long agreedCredits) {
    }

    /** The run the card started and the card as stored now. */
    public record Confirmation(UUID runId, StoredMessage card) {
    }

    /**
     * @throws ChatProblemException 404 for a conversation or card that is not the member's, 400
     *         {@code chat-card-invalid} for refused edits or an upload that is there but refused, 409
     *         {@code chat-card-images-expired} when an upload is gone or is not the member's, 409
     *         {@code chat-card-expired} past the card's expiry or for an MC video, 409
     *         {@code chat-card-estimate-changed} when the workflow's price is not the card's any more, 409
     *         {@code chat-card-changed} for a script card that is not open at the given revision
     */
    public Confirmation confirm(UUID ownerId, UUID conversationId, UUID messageId, Edits edits) {
        if (!cards.conversationOwned(ownerId, conversationId)) {
            throw ChatProblemException.conversationNotFound();
        }
        StoredMessage stored = cards.card(conversationId, messageId)
                .orElseThrow(ChatProblemException::messageNotFound);
        JsonNode card = payload(stored);
        if (CardStore.STARTED.equals(card.path("state").asString())) {
            return started(stored, card);
        }
        if (ScriptCard.TYPE.equals(card.path("type").asString(""))) {
            return confirmScript(ownerId, conversationId, stored, edits);
        }
        refuseExpiredOrRepriced(ownerId, conversationId, messageId, card);

        boolean video = "ad_video".equals(card.path("type").asString());
        List<Attachment> uploads = Attachments.fromNode(card.path("uploads"));
        boolean imageCard = video || !uploads.isEmpty();
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        ObjectNode patch = json.createObjectNode();

        if (imageCard && edits.attachments() != null) {
            Optional<List<Attachment>> replacement = Attachments.clean(edits.attachments(), 1,
                    video ? 3 : MAX_IMAGES);
            if (replacement.isPresent()) {
                uploads = replacement.get();
                patch.set("uploads", json.valueToTree(uploads));
            } else {
                errors.put(CardFields.ATTACHMENTS, attachmentsInvalid(video));
            }
        }
        AdVideoDraft draft = null;
        if (video) {
            ProductFields fields = edits.adVideo() != null ? edits.adVideo()
                    : fieldsOf(card.path("adVideo"));
            try {
                draft = AdVideoDraft.of(fields.productName(), fields.description(), fields.cta(),
                        fields.price(), fields.promotion(), ASPECT_RATIO);
                if (edits.adVideo() != null) {
                    patch.set("adVideo", json.valueToTree(new ProductFields(draft.productName(),
                            draft.description(), draft.cta(), draft.price(), draft.promotion())));
                }
            } catch (ConstraintViolationException e) {
                errors.putAll(fieldErrors(e, fields, true));
            }
        }
        if (!errors.isEmpty()) {
            throw ChatProblemException.cardInvalid(errors);
        }
        if (patch.size() > 0) {
            patch.put("state", CardStore.PENDING);
        }
        // Also without a patch: this update is where a confirm and an edit of the thread decide who came first.
        if (cards.amendOpen(messageId, patch.toString()) == 0) {
            return cards.card(conversationId, messageId).map(row -> started(row, payload(row)))
                    .orElseThrow(ChatProblemException::messageNotFound);
        }

        RunView run = start(ownerId, conversationId, messageId, card, draft, uploads, edits.acknowledgeCost());
        ObjectNode startedWith = json.createObjectNode();
        if (imageCard) {
            startedWith.set("uploads", json.valueToTree(uploads));
        }
        if (draft != null) {
            startedWith.set("adVideo", json.valueToTree(new ProductFields(draft.productName(),
                    draft.description(), draft.cta(), draft.price(), draft.promotion())));
        }
        return recorded(ownerId, conversationId, stored, run.id(), startedWith.toString());
    }

    /** Starts the script as stored. A refused start leaves the card open, so the member can still edit it. */
    private Confirmation confirmScript(UUID ownerId, UUID conversationId, StoredMessage stored, Edits edits) {
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        if (edits.revision() == null) {
            errors.put("revision", new LocalizedMessage("chat.card.field.invalid"));
        }
        if (edits.agreedCredits() == null) {
            errors.put("agreedCredits", new LocalizedMessage("chat.card.field.invalid"));
        }
        if (!errors.isEmpty()) {
            throw ChatProblemException.cardInvalid(errors);
        }
        ScriptCard card = ScriptCard.read(json, stored.payload()).orElseThrow(ChatProblemException::messageNotFound);
        if (card.revision() != edits.revision()) {
            throw ChatProblemException.cardChanged();
        }
        ComposedVideoPlan plan = ScriptPlan.of(card);
        if (cards.claimScript(stored.id(), card.revision()) == 0) {
            StoredMessage now = cards.card(conversationId, stored.id())
                    .orElseThrow(ChatProblemException::messageNotFound);
            JsonNode nowCard = payload(now);
            if (CardStore.STARTED.equals(nowCard.path("state").asString())) {
                return started(now, nowCard);
            }
            throw ChatProblemException.cardChanged();
        }
        RunView run = startScript(ownerId, conversationId, stored.id(), plan, edits);
        return recorded(ownerId, conversationId, stored, run.id(), stored.payload());
    }

    /**
     * Starts the run of a held card. A refusal opens the card again. After a database failure nobody knows whether
     * the run exists, so the card stays held: it cannot be edited, and the next press gets that run or starts it.
     */
    private RunView startScript(UUID ownerId, UUID conversationId, UUID messageId, ComposedVideoPlan plan,
            Edits edits) {
        try {
            return startScript(ownerId, messageId, plan, edits);
        } catch (DataAccessException | TransactionException e) {
            throw e;
        } catch (RuntimeException e) {
            Integer released = transactions.execute(status -> {
                cards.lockConversation(conversationId);
                return cards.releaseScript(conversationId, messageId);
            });
            if (released != null && released == 1) {
                announce(conversationId, messageId);
            }
            throw e;
        }
    }

    private RunView startScript(UUID ownerId, UUID messageId, ComposedVideoPlan plan, Edits edits) {
        try {
            return composedVideos.start(ownerId, plan, edits.agreedCredits(), edits.acknowledgeCost(),
                    KEY_PREFIX + messageId);
        } catch (ConflictException e) {
            if (!PRICE_CHANGED.equals(e.getCode())) {
                throw e;
            }
            throw ChatProblemException.cardEstimateChanged(
                    estimateBody(ScriptPlan.priced(composedVideos.quote(ownerId, plan))));
        } catch (UploadRejectedException e) {
            throw UPLOAD_GONE.equals(e.detail().code()) ? ChatProblemException.cardImagesExpired()
                    : ChatProblemException.cardInvalid(Map.of(CardFields.ATTACHMENTS, e.detail()));
        }
    }

    /**
     * A card past its expiry, or priced at something the workflow no longer costs, starts nothing. The re-priced
     * card is stored at its new price first, so the member's next confirm is checked against what they were shown.
     * A card without an expiry or an estimate (an older card, or one proposed while credits were off) skips the
     * check that needs it; an estimate that cannot be read now does not block the confirm, the credit check at the
     * start of the run still guards the balance.
     */
    private void refuseExpiredOrRepriced(UUID ownerId, UUID conversationId, UUID messageId, JsonNode card) {
        // An MC card would start a showroom run. Expired swaps Run for "Ask again", and the chat then names the
        // workflow's own page.
        if (AdVideoWorkflow.MC_ID.toString().equals(card.path("workflowId").asString(""))) {
            throw ChatProblemException.cardExpired();
        }
        Optional<Instant> expiresAt = CardEstimate.expiresAt(card);
        if (expiresAt.isPresent() && !clock.instant().isBefore(expiresAt.get())) {
            throw ChatProblemException.cardExpired();
        }
        OptionalLong priced = CardEstimate.totalOf(card);
        if (priced.isEmpty()) {
            return;
        }
        WorkflowEstimateView now;
        try {
            now = estimates.estimateOf(ownerId, UUID.fromString(card.path("workflowId").asString()));
        } catch (RuntimeException e) {
            LOG.warn("chat.card outcome=estimate_unavailable error={}", e.getClass().getSimpleName());
            return;
        }
        if (now.totalCredits() == priced.getAsLong()) {
            return;
        }
        ObjectNode repriced = json.createObjectNode();
        repriced.set("estimate", CardEstimate.node(json, now));
        repriced.put("estimatedCredits", now.totalCredits());
        if (cards.amendOpen(messageId, repriced.toString()) == 1) {
            announce(conversationId, messageId);
        }
        throw ChatProblemException.cardEstimateChanged(estimateBody(now));
    }

    private static Map<String, Object> estimateBody(WorkflowEstimateView estimate) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("totalCredits", estimate.totalCredits());
        body.put("steps", estimate.steps().stream().map(line -> {
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("order", line.stepOrder());
            step.put("type", line.type());
            step.put("credits", line.credits());
            return step;
        }).toList());
        return body;
    }

    private RunView start(UUID ownerId, UUID conversationId, UUID messageId, JsonNode card, AdVideoDraft draft,
            List<Attachment> uploads, boolean acknowledgeCost) {
        String key = KEY_PREFIX + messageId;
        List<UUID> uploadIds = uploads.stream().map(Attachment::uploadId).toList();
        try {
            if (draft != null) {
                return adVideoRuns.start(ownerId, draft, uploadIds, acknowledgeCost, key);
            }
            UUID workflowId = UUID.fromString(card.path("workflowId").asString());
            if (card.path("values").isObject()) {
                return runs.startRun(ownerId, workflowId, json.convertValue(card.path("values"), VALUES), null,
                        acknowledgeCost, key);
            }
            if (uploads.isEmpty()) {
                return runs.startRun(ownerId, workflowId, card.path("input").asString(), null, null, null,
                        acknowledgeCost, key);
            }
            String names = String.join(", ", uploads.stream().map(Attachment::fileName).toList());
            return runs.startRun(ownerId, workflowId, null, null, uploadIds, names, acknowledgeCost, key);
        } catch (UploadRejectedException e) {
            if (!UPLOAD_GONE.equals(e.detail().code())) {
                throw ChatProblemException.cardInvalid(Map.of(CardFields.ATTACHMENTS, e.detail()));
            }
            if (cards.markImagesExpired(messageId) == 1) {
                announce(conversationId, messageId);
            }
            throw ChatProblemException.cardImagesExpired();
        } catch (ConstraintViolationException e) {
            throw ChatProblemException.cardInvalid(fieldErrors(e, fieldsOf(card.path("adVideo")),
                    draft != null));
        }
    }

    /**
     * Marks the card started with the edits its run started with and appends the run message, once; a confirm
     * that lost the race changes nothing. When an edit replaced the card after its run began, the run goes on and
     * is answered, but the thread, which no longer holds the card, gets no message about it.
     */
    private Confirmation recorded(UUID ownerId, UUID conversationId, StoredMessage confirmed, UUID runId,
            String startedWithJson) {
        UUID messageId = confirmed.id();
        Optional<StoredMessage> runMessage = transactions.execute(status -> {
            cards.lockConversation(conversationId);
            if (cards.markStarted(messageId, runId, startedWithJson) == 0) {
                return Optional.empty();
            }
            return cards.append(ownerId, conversationId, "run", runPayload(runId));
        });
        if (runMessage.isPresent()) {
            announce(conversationId, messageId);
            announce(conversationId, runMessage.get().id());
        }
        return new Confirmation(runId, cards.card(conversationId, messageId).orElse(confirmed));
    }

    private Confirmation started(StoredMessage stored, JsonNode card) {
        return new Confirmation(UUID.fromString(card.path("runId").asString()), stored);
    }

    private String runPayload(UUID runId) {
        ObjectNode payload = json.createObjectNode();
        payload.put("runId", runId.toString());
        return payload.toString();
    }

    private JsonNode payload(StoredMessage message) {
        try {
            return json.readTree(message.payload());
        } catch (JacksonException e) {
            throw new IllegalStateException("chat_message.payload of a card is not JSON", e);
        }
    }

    private static ProductFields fieldsOf(JsonNode node) {
        return new ProductFields(textOrNull(node, "productName"), textOrNull(node, "description"),
                textOrNull(node, "cta"), textOrNull(node, "price"), textOrNull(node, "promotion"));
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private static LocalizedMessage attachmentsInvalid(boolean video) {
        return new LocalizedMessage("chat.card.attachments.invalid", video ? "1-3" : "1-" + MAX_IMAGES);
    }

    /** Localized messages for the fields a validation refused; never the validator's own wording. */
    private static Map<String, LocalizedMessage> fieldErrors(ConstraintViolationException e, ProductFields fields,
            boolean video) {
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        for (String field : CardFields.refused(e, fields.cta(), fields.price(), fields.promotion())) {
            errors.put(field, switch (field) {
                case CardFields.PRODUCT_NAME -> new LocalizedMessage("chat.card.productName.invalid", 200);
                case CardFields.DESCRIPTION -> new LocalizedMessage("chat.card.description.invalid", 4000);
                case CardFields.CTA, CardFields.PROMOTION -> new LocalizedMessage("chat.card.optional.invalid", 500);
                case CardFields.PRICE -> new LocalizedMessage("chat.card.optional.invalid", 200);
                case CardFields.ATTACHMENTS -> attachmentsInvalid(video);
                default -> new LocalizedMessage("chat.card.field.invalid");
            });
        }
        if (errors.isEmpty()) {
            LOG.warn("chat.card outcome=unmapped_violation", e);
            errors.put("card", new LocalizedMessage("chat.card.field.invalid"));
        }
        return errors;
    }

    private void announce(UUID conversationId, UUID messageId) {
        try {
            events.updated(conversationId, messageId);
        } catch (RuntimeException e) {
            LOG.warn("chat.card outcome=publish_failed", e);
        }
    }
}
