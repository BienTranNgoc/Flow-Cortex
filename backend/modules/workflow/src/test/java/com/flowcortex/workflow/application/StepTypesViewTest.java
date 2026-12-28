package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.PriceRow;
import com.flowcortex.credit.api.PriceTable;
import com.flowcortex.credit.api.PricingUnit;
import com.flowcortex.llm.api.CapabilityModels;
import com.flowcortex.llm.api.ModelOption;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.ParamField;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StepTypesViewTest {

    private final List<Collection<String>> modelReads = new ArrayList<>();
    private final Map<String, List<ModelOption>> models = new HashMap<>();
    private final CapabilityModels capabilityModels = capabilities -> {
        modelReads.add(List.copyOf(capabilities));
        return models;
    };
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final StepExecutorRegistry registry = new StepExecutorRegistry(List.of(
            new EchoStepExecutor(), new FailStepExecutor(), executorOf("iterate"), executorOf("drive.read"),
            executorOf("generate_video")));
    private final StepTypesView view = new StepTypesView(registry, capabilityModels, credits);

    private static StepExecutor executorOf(String type) {
        StepExecutor executor = mock(StepExecutor.class);
        when(executor.type()).thenReturn(type);
        return executor;
    }

    private StepTypesView.Entry entry(List<StepTypesView.Entry> entries, String type) {
        return entries.stream().filter(candidate -> candidate.type().equals(type)).findFirst().orElseThrow();
    }

    private static ModelOption option(String key, String tier) {
        return new ModelOption(key, "provider-" + key, null, null, tier);
    }

    @Test
    void onlyImageGenRequiresAModelPin() {
        StepExecutorRegistry withImageGen = new StepExecutorRegistry(List.of(
                new EchoStepExecutor(), executorOf("image.gen"), executorOf("llm.text")));
        List<StepTypesView.Entry> entries = new StepTypesView(withImageGen, capabilityModels, credits).list();

        assertThat(entry(entries, "image.gen").pinRequired()).isTrue();
        assertThat(entries).filteredOn(candidate -> !candidate.type().equals("image.gen"))
                .isNotEmpty().allSatisfy(candidate -> assertThat(candidate.pinRequired()).as(candidate.type())
                        .isFalse());
    }

    @Test
    void listsRegisteredAndHumanTypesInNaturalStringOrder() {
        List<String> types = view.list().stream().map(StepTypesView.Entry::type).toList();

        assertThat(types).containsExactly("APPROVAL_CHECKPOINT", "drive.read", "echo", "fail", "generate_video",
                "iterate", "qa.review");
    }

    @Test
    void everyListedTypeCarriesItsDeclaredSchema() {
        List<StepTypesView.Entry> entries = view.list();

        assertThat(entry(entries, "drive.read").schema()).isEqualTo(StepParamSchemas.schemaOf("drive.read"));
        assertThat(entry(entries, "qa.review").schema()).isEqualTo(StepParamSchemas.schemaOf("qa.review"));
        assertThat(entry(entries, "echo").schema()).isEqualTo(StepParamSchemas.schemaOf("echo"));
        assertThat(entry(entries, "echo").schema().declared()).isTrue();
        assertThat(entries).allSatisfy(entry -> assertThat(entry.schema().declared()).as(entry.type()).isTrue());
    }

    @Test
    void readsModelsOnceForEveryTypeAndListsThemByKey() {
        models.put("generate_video", List.of(option("zeta", "standard"), option("alpha", "cheap")));

        List<StepTypesView.Entry> entries = view.list();

        assertThat(modelReads).hasSize(1);
        assertThat(modelReads.getFirst()).containsExactlyInAnyOrder("APPROVAL_CHECKPOINT", "drive.read", "echo",
                "fail", "generate_video", "iterate", "qa.review");
        assertThat(entry(entries, "generate_video").models()).extracting(ModelOption::modelKey)
                .containsExactly("alpha", "zeta");
    }

    @Test
    void listsTiersInTheirOwnOrderAndOnlyThoseAModelCarries() {
        models.put("generate_video", List.of(option("a", "vn_native"), option("b", "cheap"), option("c", null),
                option("d", "premium"), option("e", "premium")));

        assertThat(entry(view.list(), "generate_video").tiers()).containsExactly("cheap", "premium", "vn_native");
    }

    @Test
    void aTypeWithNoRowsHasNoModelsAndNoTiers() {
        StepTypesView.Entry echo = entry(view.list(), "echo");

        assertThat(echo.models()).isEmpty();
        assertThat(echo.tiers()).isEmpty();
    }

    @Test
    void narrowsTheIterateChildTypesToTheRegisteredOnes() {
        ParamField child = entry(view.list(), "iterate").schema().fields().stream()
                .filter(field -> field.key().equals("child")).findFirst().orElseThrow();
        ParamField childType = child.fields().stream().filter(field -> field.key().equals("type")).findFirst()
                .orElseThrow();

        assertThat(childType.choices()).containsExactly("echo", "fail");
        assertThat(childType.required()).isTrue();
    }

    @Test
    void withCreditsOnReadsEveryTablesOnceAndSortsTheRows() {
        when(credits.enabled()).thenReturn(true);
        PriceRow late = row(PricingUnit.PER_SECOND_VIDEO, "veo", "m2", null);
        PriceRow noModel = row(PricingUnit.PER_SECOND_VIDEO, "veo", null, null);
        PriceRow early = row(PricingUnit.PER_SECOND_VIDEO, "fal", "m9", null);
        PriceRow byUnit = row(PricingUnit.PER_IMAGE, "veo", "m2", null);
        when(credits.priceTables(any())).thenReturn(Map.of(
                "generate_video", new PriceTable("rate_card", List.of(late, byUnit, noModel, early), 30L)));

        List<StepTypesView.Entry> entries = view.list();

        verify(credits, times(1)).priceTables(any());
        PriceTable table = entry(entries, "generate_video").prices();
        assertThat(table.estimatorKind()).isEqualTo("rate_card");
        assertThat(table.creditsPerRun()).isEqualTo(30L);
        assertThat(table.rows()).containsExactly(early, noModel, byUnit, late);
        assertThat(entry(entries, "echo").prices()).isNull();
    }

    @Test
    void withCreditsOffPricesAreNullAndNothingIsPriced() {
        when(credits.enabled()).thenReturn(false);

        assertThat(view.list()).allSatisfy(entry -> assertThat(entry.prices()).isNull());
        verify(credits, never()).priceTables(any());
    }

    private List<StepTypesView.Entry> shippedEntries() {
        StepExecutorRegistry shipped = new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC());
        return new StepTypesView(shipped, capabilityModels, credits).list();
    }

    @Test
    void aTypeOnlyTheServerUsesIsNotListed() {
        assertThat(shippedEntries()).extracting(StepTypesView.Entry::type).contains("transcribe")
                .doesNotContain("timeline_audio", "hear_speech", "clip_frames");
    }

    @Test
    void remoteAndIngestStepsAreFileSourcesAndInlineStepsAreNot() {
        StepExecutorRegistry withInline = new StepExecutorRegistry(List.of(
                new EchoStepExecutor(), executorOf("tts"), executorOf("image.gen"),
                new IngestStepExecutor("ingest_video", "video/", "video", mock(MediaJobs.class))));
        List<StepTypesView.Entry> inline = new StepTypesView(withInline, capabilityModels, credits).list();
        List<StepTypesView.Entry> shipped = shippedEntries();

        assertThat(entry(shipped, "fetch_video").files().source()).isTrue();
        assertThat(entry(shipped, "ingest_image").files().source()).isTrue();
        assertThat(entry(shipped, "flip").files().source()).isTrue();
        assertThat(entry(inline, "ingest_video").files().source()).isTrue();
        assertThat(entry(inline, "tts").files().source()).isFalse();
        assertThat(entry(inline, "image.gen").files().source()).isFalse();
        assertThat(entry(inline, "echo").files().source()).isFalse();
    }

    @Test
    void exactlyTheElevenFileReadingOpsReadOnlyFromSources() {
        assertThat(shippedEntries().stream().filter(candidate -> candidate.files().remoteSourcesOnly())
                .map(StepTypesView.Entry::type).toList())
                .containsExactlyInAnyOrder("caption_burn", "clean_overlay", "concat_video", "contact_sheet",
                        "derive", "detect_shots", "flip", "grade_match", "inspect", "reframe", "still");
    }

    @Test
    void everyEntryCarriesTheDeclaredFilePorts() {
        StepTypesView.Files still = entry(shippedEntries(), "still").files();
        assertThat(still.inputs()).isEqualTo(StepFileInputs.declared("still").orElseThrow());
        assertThat(still.outputs()).containsExactly(new StepTypesView.FileOutput("still.mp4", "video"));

        StepTypesView.Files fetch = entry(shippedEntries(), "fetch_video").files();
        assertThat(fetch.inputs()).isEmpty();
        assertThat(fetch.outputs()).containsExactly(new StepTypesView.FileOutput("audio", "audio"),
                new StepTypesView.FileOutput("video", "video"));

        StepExecutorRegistry withLlm = new StepExecutorRegistry(List.of(new EchoStepExecutor(),
                executorOf("llm.text")));
        StepTypesView.Files llm = entry(new StepTypesView(withLlm, capabilityModels, credits).list(), "llm.text")
                .files();
        assertThat(llm.inputs()).isNull();
        assertThat(llm.outputs()).isNull();
    }

    private static PriceRow row(PricingUnit unit, String provider, String model, Map<String, Object> dimensions) {
        return new PriceRow(unit, provider, model, dimensions, BigDecimal.ONE, false);
    }
}
