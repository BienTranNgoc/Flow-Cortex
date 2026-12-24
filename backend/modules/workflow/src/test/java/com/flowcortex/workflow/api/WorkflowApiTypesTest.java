package com.flowcortex.workflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.shared.web.LocalizedMessage;
import jakarta.validation.ConstraintViolationException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkflowApiTypesTest {

    private static final List<String> SCENES = List.of("The lamp on a desk", "The lamp lights up", "A hand turns it off");

    @Test
    void theFilmIsAnAdVideoThatStartsOnItsOwnPageLikeMc() {
        assertThat(AdVideoWorkflow.isAdVideo(AdVideoWorkflow.FILM_ID)).isTrue();
        assertThat(AdVideoWorkflow.startsOnOwnPageOnly(AdVideoWorkflow.FILM_ID)).isTrue();
        assertThat(AdVideoWorkflow.startsOnOwnPageOnly(AdVideoWorkflow.MC_ID)).isTrue();
        assertThat(AdVideoWorkflow.startsOnOwnPageOnly(AdVideoWorkflow.ID)).isFalse();
        assertThat(AdVideoWorkflow.isAdVideo(UUID.randomUUID())).isFalse();
    }

    @Test
    void aFilmDraftNeedsThreeTrimmedScenesAndLandscape() {
        AdVideoDraft film = draft("film-v1", "16:9", List.of("  The lamp on a desk ", SCENES.get(1), SCENES.get(2)));
        assertThat(film.sceneTexts()).isEqualTo(SCENES);

        assertThat(brokenFields("film-v1", "9:16", SCENES)).containsExactly("aspectRatioOfTemplate");
        assertThat(brokenFields("showroom-v1", "16:9", null)).containsExactly("aspectRatioOfTemplate");
        assertThat(brokenFields("mc-v1", "9:16", SCENES)).containsExactly("sceneTextsOfTemplate");
        assertThat(brokenFields("film-v1", "16:9", null)).containsExactly("sceneTextsOfTemplate");
        assertThat(brokenFields("film-v1", "16:9", SCENES.subList(0, 2))).containsExactly("sceneTexts");
        assertThat(brokenFields("film-v1", "16:9", List.of(SCENES.get(0), "   short   ", SCENES.get(2)))).singleElement()
                .asString().startsWith("sceneTexts[1]");
        assertThat(brokenFields("film-v1", "16:9", List.of(SCENES.get(0), SCENES.get(1), "x".repeat(501))))
                .singleElement().asString().startsWith("sceneTexts[2]");
    }

    @Test
    void aFilmDraftTakesNoVoiceMcBackgroundOrSceneNote() {
        for (List<String> extra : List.of(
                Arrays.asList("male", null, null, null, null),
                Arrays.asList(null, "mc-nu-tre", null, null, null),
                Arrays.asList(null, null, "bg-warm-wood", null, null),
                Arrays.asList(null, null, null, "warm light", null),
                Arrays.asList(null, null, null, null, "music_only"))) {
            assertThatThrownBy(() -> AdVideoDraft.of("Lamp", "Desc", null, null, null, "16:9", "film-v1", extra.get(0),
                    extra.get(1), extra.get(2), extra.get(3), extra.get(4), false, SCENES))
                    .isInstanceOf(ConstraintViolationException.class);
        }
    }

    private static AdVideoDraft draft(String template, String aspectRatio, List<String> scenes) {
        return AdVideoDraft.of("Lamp", "Desc", null, null, null, aspectRatio, template, null, null, null, null, null,
                false, scenes);
    }

    private static List<String> brokenFields(String template, String aspectRatio, List<String> scenes) {
        try {
            draft(template, aspectRatio, scenes);
            return List.of();
        } catch (ConstraintViolationException e) {
            return e.getConstraintViolations().stream().map(violation -> violation.getPropertyPath().toString())
                    .toList();
        }
    }

    @Test
    void adVideoDraftConstructorsValidationAndUploads() {
        AdVideoDraft d1 = new AdVideoDraft("Mug", "Desc", "Buy", "$10", "50%", "9:16");
        assertThat(d1.templateId()).isEqualTo("showroom-v1");
        assertThat(d1.autoApprove()).isFalse();

        AdVideoDraft d2 = new AdVideoDraft("Mug", "Desc", null, null, null, "9:16",
                "mc-v1", "female", "mc1", "bg1", "note");
        assertThat(d2.templateId()).isEqualTo("mc-v1");
        assertThat(d2.audioMode()).isNull();

        AdVideoDraft d3 = new AdVideoDraft("Mug", "Desc", null, null, null, "9:16",
                "showroom-v1", "male", null, null, null, "music_only");
        assertThat(d3.audioMode()).isEqualTo("music_only");

        AdVideoDraft ofShort = AdVideoDraft.of("  Mug  ", "  Desc  ", "  Buy ", " $10 ", " 50% ", "9:16");
        assertThat(ofShort.productName()).isEqualTo("Mug");
        assertThat(ofShort.cta()).isEqualTo("Buy");

        AdVideoDraft ofMid = AdVideoDraft.of("Mug", "Desc", null, null, null, "9:16",
                "   ", "  ", " mc1 ", " bg1 ", " note ");
        assertThat(ofMid.templateId()).isEqualTo("showroom-v1");
        assertThat(ofMid.voiceGender()).isNull();
        assertThat(ofMid.mcPresetId()).isEqualTo("mc1");

        AdVideoDraft ofAudio = AdVideoDraft.of("Mug", "Desc", null, null, null, "9:16",
                "showroom-v1", "female", null, null, null, "  music_only ");
        assertThat(ofAudio.audioMode()).isEqualTo("music_only");

        AdVideoDraft ofBlankAudio = AdVideoDraft.of("Mug", "Desc", null, null, null, "9:16",
                null, null, null, null, null, "  ", true);
        assertThat(ofBlankAudio.audioMode()).isNull();
        assertThat(ofBlankAudio.autoApprove()).isTrue();

        assertThatThrownBy(() -> AdVideoDraft.of("Mug", "Desc", "   ", null, null, "9:16"))
                .isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> AdVideoDraft.of("Mug", "Desc", null, "   ", null, "9:16"))
                .isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> AdVideoDraft.of("Mug", "Desc", null, null, "   ", "9:16"))
                .isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> AdVideoDraft.of("Mug", "Desc", null, null, null, "9:16",
                "mc-v1", "male", null, null, null, "music_only", false))
                .isInstanceOf(ConstraintViolationException.class);

        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        AdVideoDraft.requireUploads(List.of(u1, u2));
        assertThatThrownBy(() -> AdVideoDraft.requireUploads(null))
                .isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> AdVideoDraft.requireUploads(List.of(u1, u1)))
                .isInstanceOf(ConstraintViolationException.class);
        List<UUID> withNull = new ArrayList<>();
        withNull.add(null);
        assertThatThrownBy(() -> AdVideoDraft.requireUploads(withNull))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void paramFieldAndStepParamSchemaCoverValidationAndFactories() {
        assertThat(ParamField.Kind.TEXT.wire()).isEqualTo("text");
        ParamField text = ParamField.text("prompt").asRequired().withMaxLength(5).withDefault("hello");
        ParamField integer = ParamField.integer("count").between(1, 10).withDefault(5);
        ParamField atLeast = ParamField.number("score").atLeast(0).withDefault(1.5);
        ParamField bool = ParamField.bool("flag").withDefault(true);
        ParamField choice = ParamField.choice("mode", List.of("a", "b")).withDefault("a");
        ParamField json = ParamField.json("payload");
        ParamField map = ParamField.map("headers").withMaxItems(5);
        ParamField obj = ParamField.object("cfg", true, ParamField.text("k"));
        ParamField plainList = ParamField.list("items", true).withMaxItems(3);
        ParamField objList = ParamField.list("rows", false, ParamField.text("name"));
        assertThat(plainList.closed()).isNull();
        assertThat(objList.closed()).isFalse();
        assertThat(atLeast.min()).isEqualByComparingTo("0");
        assertThat(json.kind()).isEqualTo(ParamField.Kind.JSON);
        assertThat(map.maxItems()).isEqualTo(5);
        assertThat(obj.closed()).isTrue();
        assertThat(bool.defaultValue()).isEqualTo(true);
        assertThat(choice.choices()).containsExactly("a", "b");

        assertThatThrownBy(() -> new ParamField(null, ParamField.Kind.TEXT, false, null, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ParamField("  ", ParamField.Kind.TEXT, false, null, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ParamField("k", null, false, null, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ParamField("k", ParamField.Kind.CHOICE, false, null, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ParamField("k", ParamField.Kind.CHOICE, false, List.of(), null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ParamField("k", ParamField.Kind.TEXT, false, null, null, null, null, null, null, null,
                List.of(ParamField.text("a"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ParamField("k", ParamField.Kind.LIST, false, List.of("a"), null, null, null, null, null, null,
                List.of(ParamField.text("a"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.integer("k").between(10, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.object("k", true, ParamField.text("dup"), ParamField.text("dup")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.choice("c", List.of("a")).withDefault("b"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.choice("c", List.of("a")).withDefault(123))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.text("t").withMaxLength(2).withDefault("abc"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.text("t").withDefault(123))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.bool("b").withDefault("true"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.integer("i").withDefault("5"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.integer("i").withDefault(1.5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.integer("i").between(1, 5).withDefault(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ParamField.integer("i").between(1, 5).withDefault(6))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(ParamField.number("n").withDefault(new BigDecimal("2.5")).defaultValue())
                .isEqualTo(new BigDecimal("2.5"));
        assertThatThrownBy(() -> ParamField.json("j").withDefault("x"))
                .isInstanceOf(IllegalArgumentException.class);

        StepParamSchema undeclared = StepParamSchema.undeclared();
        assertThat(undeclared.declared()).isFalse();
        StepParamSchema open = StepParamSchema.open(text, integer);
        assertThat(open.closed()).isFalse();
        StepParamSchema closed = StepParamSchema.closed(text);
        assertThat(closed.closed()).isTrue();
        StepParamSchema nullFields = new StepParamSchema(false, false, null);
        assertThat(nullFields.fields()).isEmpty();

        assertThatThrownBy(() -> new StepParamSchema(false, true, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StepParamSchema(false, false, List.of(text)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StepParamSchema.open(ParamField.text("model")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void apiViewsAndExceptionsRetainValuesAndRedactUrls() {
        UUID id = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-01T10:00:00Z");

        LocalizedMessage sideMsg = new LocalizedMessage("bad.side");
        InvalidVersionSideException sideEx = new InvalidVersionSideException("from", sideMsg);
        assertThat(sideEx.field()).isEqualTo("from");
        assertThat(sideEx.detail()).isEqualTo(sideMsg);

        RunInputView inputView = new RunInputView("image", "image", "image/png", "https://secret.example/x", now);
        assertThat(inputView.toString()).contains("<redacted>").doesNotContain("secret.example");

        RunOutputUrlView urlView = new RunOutputUrlView("https://secret.example/y", now);
        assertThat(urlView.toString()).contains("<redacted>").doesNotContain("secret.example");

        RunStepView step16 = new RunStepView(id, 1, "llm", "completed", "in", "out", null, now, now,
                100, 1, null, 1, now, List.of(), "inline");
        assertThat(step16.children()).isEmpty();
        assertThat(step16.editRevision()).isEqualTo(1);

        RunStepView step17 = new RunStepView(id, 1, "iterate", "completed", "in", "out", null, now, now,
                100, 1, null, 1, now, List.of(), "inline", List.of());
        assertThat(step17.editable()).isFalse();

        RunFeedbackView feedback = new RunFeedbackView("down", "slow", "took long", now);
        AccessLogEntryView accessLog = new AccessLogEntryView(id, now, userId, "Alice", "1.2.3.0/24", "UA");
        AdminRunFilter runFilter = new AdminRunFilter("running", wfId, now, now);
        VisibilityAuditEntryView audit = new VisibilityAuditEntryView(id, now, userId, "Alice",
                WorkflowVisibility.PRIVATE, WorkflowVisibility.PUBLIC, "owner", "1.2.3.0/24", "UA");
        StepEditView stepEdit = new StepEditView(id, id, "{}", List.of(), BigDecimal.ONE, now, 2);
        AdminWorkflowRow wfRow = new AdminWorkflowRow(wfId, "WF", userId, "a@b.com", "published", true, 2,
                10, 3, now, now, now);
        WorkflowReportView report = new WorkflowReportView(wfRow, Map.of("completed", 10L), now,
                List.of(new DayCount(LocalDate.of(2026, 12, 1), 3, 0)));
        AdminRunView adminRun = new AdminRunView(id, wfId, "WF", userId, "a@b.com", "completed", null, now, now, 5L);
        RunStepOutputEdited edited = new RunStepOutputEdited(id, userId);
        CompletedRuns.CompletedRunRef ref = new CompletedRuns.CompletedRunRef(id, wfId, now);
        BuilderSummaryView summary = new BuilderSummaryView(5, 2, 100);
        AdminRunStepView adminStep = new AdminRunStepView(1, "llm", "inline", "completed", 1, 1, 100,
                null, null, now, now, now);
        AdminRunDetailView adminDetail = new AdminRunDetailView(id, wfId, "WF", userId, "a@b.com", "completed",
                null, now, now, 5L, List.of(adminStep));
        AdminWorkflowFilter wfFilter = new AdminWorkflowFilter("published", "test", false);
        RunInsightView insight = new RunInsightView("Headline", List.of("h1"));
        MediaJobView mediaJob = new MediaJobView(id, id, 1, "video", "running", 1, 1, now, now, now, now,
                50, null, null, now, null);
        WorkflowView wfView = new WorkflowView(wfId, userId, "WF", WorkflowVisibility.PUBLIC, now, now, List.of(),
                true, "published", null, null);
        MarketplaceItemView itemView = new MarketplaceItemView(wfView, "Alice", new BigDecimal("4.50"), 2, 10, true);

        assertThat(feedback.verdict()).isEqualTo("down");
        assertThat(accessLog.network()).isEqualTo("1.2.3.0/24");
        assertThat(runFilter.status()).isEqualTo("running");
        assertThat(audit.toVisibility()).isEqualTo(WorkflowVisibility.PUBLIC);
        assertThat(stepEdit.revision()).isEqualTo(2);
        assertThat(report.workflow()).isEqualTo(wfRow);
        assertThat(adminRun.creditsCharged()).isEqualTo(5L);
        assertThat(edited.runId()).isEqualTo(id);
        assertThat(ref.workflowId()).isEqualTo(wfId);
        assertThat(summary.totalRuns()).isEqualTo(100);
        assertThat(adminDetail.steps()).containsExactly(adminStep);
        assertThat(wfFilter.q()).isEqualTo("test");
        assertThat(insight.headline()).isEqualTo("Headline");
        assertThat(mediaJob.capability()).isEqualTo("video");
        assertThat(itemView.bookmarked()).isTrue();
    }
}
