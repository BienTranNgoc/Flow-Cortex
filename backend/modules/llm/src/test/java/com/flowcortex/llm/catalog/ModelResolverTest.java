package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.AdapterStatus;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolution.Code;
import com.flowcortex.llm.api.ModelResolution.ModelLess;
import com.flowcortex.llm.api.ModelResolution.Refused;
import com.flowcortex.llm.api.ModelResolution.Resolved;
import com.flowcortex.llm.api.ModelResolveRequest;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class ModelResolverTest {

    private static final Function<ModelRow, AdapterStatus> ALL_READY = row -> AdapterStatus.READY;

    /** Rows of provider {@code byteplus} are never ready; every other provider is. */
    private static final Function<ModelRow, AdapterStatus> BYTEPLUS_MISSING = row ->
            "byteplus".equals(row.providerKey()) ? AdapterStatus.PROVIDER_NOT_REGISTERED : AdapterStatus.READY;

    private static ModelRow row(String capability, String modelKey, String providerKey, boolean enabled,
            boolean notImplemented) {
        return new ModelRow(capability, modelKey, providerKey, "text", enabled, notImplemented, null);
    }

    private static ModelRow row(String capability, String modelKey, String providerKey, boolean enabled,
            boolean notImplemented, String tier) {
        return new ModelRow(capability, modelKey, providerKey, "text", enabled, notImplemented, tier);
    }

    private static ModelRow on(String capability, String modelKey) {
        return row(capability, modelKey, "gemini", true, false, null);
    }

    private static ModelRow on(String capability, String modelKey, String tier) {
        return row(capability, modelKey, "gemini", true, false, tier);
    }

    private static CatalogSnapshot snapshot(Map<String, Boolean> capabilities, ModelRow... rows) {
        return CatalogSnapshot.of(capabilities, List.of(rows));
    }

    private static ModelResolution resolve(String capability, String pin, CatalogSnapshot snapshot,
            Function<ModelRow, AdapterStatus> readiness) {
        return ModelResolver.resolve(capability, pin, snapshot, readiness);
    }

    private static ModelResolution resolve(ModelResolveRequest request, CatalogSnapshot snapshot,
            Function<ModelRow, AdapterStatus> readiness) {
        return ModelResolver.resolve(request, snapshot, readiness);
    }

    private static Refused refused(ModelResolution resolution) {
        assertThat(resolution).isInstanceOf(Refused.class);
        return (Refused) resolution;
    }

    @Test
    void anUnprimedSnapshotRefusesCatalogUnavailable() {
        Refused refusal = refused(resolve("translate", null, CatalogSnapshot.unprimed(), ALL_READY));

        assertThat(refusal.code()).isEqualTo(Code.CATALOG_UNAVAILABLE);
        assertThat(refusal.capability()).isEqualTo("translate");
        assertThat(refusal.runnableModelKeys()).isEmpty();
    }

    @Test
    void aPinDoesNotReviveAnUnprimedSnapshot() {
        Refused refusal = refused(resolve("translate", "gemini-3.8-flash", CatalogSnapshot.unprimed(), ALL_READY));

        assertThat(refusal.code()).isEqualTo(Code.CATALOG_UNAVAILABLE);
    }

    @Test
    void anUnknownCapabilityIsRefused() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", true), on("translate", "gemini-3.8-flash"));

        assertThat(refused(resolve("image.gen", null, snapshot, ALL_READY)).code())
                .isEqualTo(Code.UNKNOWN_CAPABILITY);
    }

    @Test
    void aSwitchedOffCapabilityIsRefusedAndListsNoRunnableKey() {
        CatalogSnapshot snapshot = snapshot(Map.of("generate_video", false), on("generate_video", "veo-3"));

        Refused refusal = refused(resolve("generate_video", null, snapshot, ALL_READY));

        assertThat(refusal.code()).isEqualTo(Code.CAPABILITY_DISABLED);
        assertThat(refusal.runnableModelKeys()).isEmpty();
    }

    @Test
    void aPinCannotReviveASwitchedOffCapability() {
        CatalogSnapshot snapshot = snapshot(Map.of("generate_video", false), on("generate_video", "veo-3"));

        Refused refusal = refused(resolve("generate_video", "veo-3", snapshot, ALL_READY));

        assertThat(refusal.code()).isEqualTo(Code.CAPABILITY_DISABLED);
        assertThat(refusal.runnableModelKeys()).isEmpty();
    }

    @Test
    void aCapabilityWithoutModelRowsIsModelLess() {
        CatalogSnapshot snapshot = snapshot(Map.of("echo", true));

        assertThat(resolve("echo", null, snapshot, ALL_READY)).isEqualTo(new ModelLess("echo"));
    }

    @Test
    void oneRunnableRowAmongDisabledOnesResolves() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", true), on("translate", "gemini-3.8-flash"),
                row("translate", "gemini-3.5-flash-lite", "gemini", false, false));

        assertThat(resolve("translate", null, snapshot, ALL_READY))
                .isEqualTo(new Resolved("translate", "gemini-3.8-flash", "gemini", "text"));
    }

    @Test
    void onlyDisabledRowsRefuseNoModelWithNoKeys() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", true),
                row("translate", "gemini-3.5-flash-lite", "gemini", false, false),
                row("translate", "gemini-3.8-flash", "gemini", false, false));

        Refused refusal = refused(resolve("translate", null, snapshot, ALL_READY));

        assertThat(refusal.code()).isEqualTo(Code.NO_MODEL);
        assertThat(refusal.runnableModelKeys()).isEmpty();
    }

    @Test
    void severalRunnableRowsAndNoPinAreAmbiguousWithKeysAscending() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", true), on("translate", "gemini-3.8-flash"),
                on("translate", "gemini-3.5-flash-lite"));

        Refused refusal = refused(resolve("translate", null, snapshot, ALL_READY));

        assertThat(refusal.code()).isEqualTo(Code.AMBIGUOUS);
        assertThat(refusal.runnableModelKeys()).containsExactly("gemini-3.5-flash-lite", "gemini-3.8-flash");
    }

    @Test
    void aNotImplementedRowIsNotRunnable() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", true),
                row("translate", "gemini-x", "gemini", true, true));

        assertThat(refused(resolve("translate", null, snapshot, ALL_READY)).code()).isEqualTo(Code.NO_MODEL);
    }

    @Test
    void aRowWhoseProviderIsNotReadyIsNotCounted() {
        CatalogSnapshot snapshot = snapshot(Map.of("generate_video", true),
                row("generate_video", "seedance-1-pro", "byteplus", true, false),
                row("generate_video", "veo-3", "gemini", true, false));

        assertThat(resolve("generate_video", null, snapshot, BYTEPLUS_MISSING))
                .isEqualTo(new Resolved("generate_video", "veo-3", "gemini", "text"));
    }

    @Test
    void rowsThatExistButNoneRunnableRefuseNoModelNotModelLess() {
        CatalogSnapshot snapshot = snapshot(Map.of("generate_video", true),
                row("generate_video", "seedance-1-pro", "byteplus", true, false));

        Refused refusal = refused(resolve("generate_video", null, snapshot, BYTEPLUS_MISSING));

        assertThat(refusal.code()).isEqualTo(Code.NO_MODEL);
        assertThat(refusal.runnableModelKeys()).isEmpty();
    }

    @Test
    void aPinnedRunnableModelResolves() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", true), on("translate", "gemini-3.8-flash"),
                on("translate", "gemini-3.5-flash-lite"));

        assertThat(resolve("translate", "gemini-3.8-flash", snapshot, ALL_READY))
                .isEqualTo(new Resolved("translate", "gemini-3.8-flash", "gemini", "text"));
    }

    @Test
    void aPinToAnUnknownModelNeverFallsBack() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", true), on("translate", "gemini-3.8-flash"));

        Refused refusal = refused(resolve("translate", "gemini-9", snapshot, ALL_READY));

        assertThat(refusal.code()).isEqualTo(Code.UNKNOWN_MODEL);
        assertThat(refusal.runnableModelKeys()).containsExactly("gemini-3.8-flash");
    }

    @Test
    void aPinOnACapabilityWithoutRowsIsAnUnknownModel() {
        CatalogSnapshot snapshot = snapshot(Map.of("echo", true));

        assertThat(refused(resolve("echo", "gemini-3.8-flash", snapshot, ALL_READY)).code())
                .isEqualTo(Code.UNKNOWN_MODEL);
    }

    @Test
    void aPinToAModelNotImplementedIsRefusedBeforeReadinessIsLooked() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", true),
                row("translate", "gemini-x", "byteplus", true, true));

        assertThat(refused(resolve("translate", "gemini-x", snapshot, BYTEPLUS_MISSING)).code())
                .isEqualTo(Code.NOT_IMPLEMENTED);
    }

    @Test
    void aPinToAModelWhoseProviderIsNotReadyIsRefused() {
        CatalogSnapshot snapshot = snapshot(Map.of("generate_video", true),
                row("generate_video", "seedance-1-pro", "byteplus", true, false));

        assertThat(refused(resolve("generate_video", "seedance-1-pro", snapshot, BYTEPLUS_MISSING)).code())
                .isEqualTo(Code.PROVIDER_UNAVAILABLE);
    }

    @Test
    void aPinToASwitchedOffModelWithAReadyAdapterIsRefused() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", true),
                row("translate", "gemini-3.5-flash-lite", "gemini", false, false),
                on("translate", "gemini-3.8-flash"));

        Refused refusal = refused(resolve("translate", "gemini-3.5-flash-lite", snapshot, ALL_READY));

        assertThat(refusal.code()).isEqualTo(Code.DISABLED_MODEL);
        assertThat(refusal.runnableModelKeys()).containsExactly("gemini-3.8-flash");
    }

    @Test
    void theRunnableRuleNeedsEnabledImplementedAndReady() {
        assertThat(ModelResolver.runnable(on("c", "m"), ALL_READY)).isTrue();
        assertThat(ModelResolver.runnable(row("c", "m", "gemini", false, false), ALL_READY)).isFalse();
        assertThat(ModelResolver.runnable(row("c", "m", "gemini", true, true), ALL_READY)).isFalse();
        assertThat(ModelResolver.runnable(row("c", "m", "byteplus", true, false), BYTEPLUS_MISSING)).isFalse();
    }

    @Test
    void runnableKeysAreAscendingAndEmptyForASwitchedOffOrUnknownCapability() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", false, "summarize", true),
                on("translate", "gemini-3.8-flash"), on("summarize", "b"), on("summarize", "a"));

        assertThat(ModelResolver.runnableKeys("translate", snapshot, ALL_READY)).isEmpty();
        assertThat(ModelResolver.runnableKeys("summarize", snapshot, ALL_READY)).containsExactly("a", "b");
        assertThat(ModelResolver.runnableKeys("unknown", snapshot, ALL_READY)).isEmpty();
    }

    @Test
    void explicitModelPinResolvesExactRunnableModelAcrossTiers() {
        CatalogSnapshot snapshot = snapshot(Map.of("llm.text", true),
                on("llm.text", "gemini-2.5-flash-lite", "cheap"),
                on("llm.text", "gemini-2.5-flash", "standard"),
                on("llm.text", "gemini-2.5-pro", "premium"));

        ModelResolveRequest request = new ModelResolveRequest("llm.text", "gemini-2.5-pro", null,
                "gemini-2.5-flash", true);

        assertThat(resolve(request, snapshot, ALL_READY))
                .isEqualTo(new Resolved("llm.text", "gemini-2.5-pro", "gemini", "text"));
    }

    @Test
    void modelPinTakesPrecedenceOverTierPinWhenBothPresent() {
        CatalogSnapshot snapshot = snapshot(Map.of("llm.text", true),
                on("llm.text", "gemini-2.5-flash-lite", "cheap"),
                on("llm.text", "gemini-2.5-pro", "premium"));

        ModelResolveRequest request = new ModelResolveRequest("llm.text", "gemini-2.5-pro", "cheap",
                "gemini-2.5-flash-lite", true);

        assertThat(resolve(request, snapshot, ALL_READY))
                .isEqualTo(new Resolved("llm.text", "gemini-2.5-pro", "gemini", "text"));
    }

    @Test
    void tierPinResolvesLexicographicallySmallestRunnableModelInTier() {
        CatalogSnapshot snapshot = snapshot(Map.of("llm.text", true),
                row("llm.text", "gemini-2.0-standard", "gemini", false, false, "standard"),
                row("llm.text", "gemini-2.1-standard", "byteplus", true, false, "standard"),
                on("llm.text", "gemini-3.8-flash", "standard"),
                on("llm.text", "gemini-2.5-flash", "standard"),
                on("llm.text", "gemini-2.5-flash-lite", "cheap"));

        ModelResolveRequest request = new ModelResolveRequest("llm.text", null, "standard", null, true);

        assertThat(resolve(request, snapshot, BYTEPLUS_MISSING))
                .isEqualTo(new Resolved("llm.text", "gemini-2.5-flash", "gemini", "text"));
    }

    @Test
    void unknownOrEmptyTierPinRefusesNoModelInTierWithAllRunnableKeys() {
        CatalogSnapshot snapshot = snapshot(Map.of("llm.text", true),
                on("llm.text", "gemini-2.5-flash-lite", "cheap"),
                row("llm.text", "gemini-2.5-pro", "gemini", false, false, "premium"));

        Refused unknownTier = refused(resolve(
                new ModelResolveRequest("llm.text", null, "ultra", null, true), snapshot, ALL_READY));
        assertThat(unknownTier.code()).isEqualTo(Code.NO_MODEL_IN_TIER);
        assertThat(unknownTier.runnableModelKeys()).containsExactly("gemini-2.5-flash-lite");

        Refused emptyTier = refused(resolve(
                new ModelResolveRequest("llm.text", null, "premium", null, true), snapshot, ALL_READY));
        assertThat(emptyTier.code()).isEqualTo(Code.NO_MODEL_IN_TIER);
        assertThat(emptyTier.runnableModelKeys()).containsExactly("gemini-2.5-flash-lite");
    }

    @Test
    void aCheapPinWithNoRunnableCheapRowRunsOnTheFreeLocalDefaultOnly() {
        ModelRow local = row("llm.text", "ollama/local", "ollama", true, false, "standard");
        ModelRow paid = on("llm.text", "gemini-2.5-flash", "standard");
        ModelRow liteWithoutKey = row("llm.text", "gemini-2.5-flash-lite", "byteplus", true, false, "cheap");
        CatalogSnapshot snapshot = snapshot(Map.of("llm.text", true), local, paid, liteWithoutKey);

        assertThat(resolve(new ModelResolveRequest("llm.text", null, "cheap", "ollama/local", true), snapshot,
                BYTEPLUS_MISSING)).isEqualTo(new Resolved("llm.text", "ollama/local", "ollama", "text"));
        assertThat(resolve(new ModelResolveRequest("llm.text", null, "cheap", "ollama/local", true), snapshot,
                ALL_READY)).isEqualTo(new Resolved("llm.text", "gemini-2.5-flash-lite", "byteplus", "text"));
        assertThat(refused(resolve(new ModelResolveRequest("llm.text", null, "cheap", "gemini-2.5-flash", true),
                snapshot, BYTEPLUS_MISSING)).code()).isEqualTo(Code.NO_MODEL_IN_TIER);
        assertThat(refused(resolve(new ModelResolveRequest("llm.text", null, "premium", "ollama/local", true),
                snapshot, BYTEPLUS_MISSING)).code()).isEqualTo(Code.NO_MODEL_IN_TIER);
        assertThat(refused(resolve(new ModelResolveRequest("llm.text", null, "cheap", "ollama/local", false),
                snapshot, BYTEPLUS_MISSING)).code()).isEqualTo(Code.NO_MODEL_IN_TIER);
    }

    @Test
    void blankAndWhitespacePinsNormalizeToUnpinned() {
        CatalogSnapshot snapshot = snapshot(Map.of("llm.text", true),
                on("llm.text", "gemini-2.5-flash-lite", "cheap"),
                on("llm.text", "gemini-2.5-flash", "standard"));

        ModelResolveRequest request = new ModelResolveRequest("llm.text", "", "   ", "gemini-2.5-flash", true);

        assertThat(resolve(request, snapshot, ALL_READY))
                .isEqualTo(new Resolved("llm.text", "gemini-2.5-flash", "gemini", "text"));
    }

    @Test
    void unpinnedDefaultChainPrefersDefaultModelThenStandardTierThenSoleRunnableThenAmbiguous() {
        CatalogSnapshot withDefault = snapshot(Map.of("llm.text", true),
                on("llm.text", "gemini-2.5-flash-lite", "cheap"),
                on("llm.text", "gemini-2.5-flash", "standard"),
                on("llm.text", "gemini-2.5-pro", "premium"));

        assertThat(resolve(new ModelResolveRequest("llm.text", null, null, "gemini-2.5-pro", true),
                withDefault, ALL_READY))
                .isEqualTo(new Resolved("llm.text", "gemini-2.5-pro", "gemini", "text"));

        CatalogSnapshot defaultDisabled = snapshot(Map.of("llm.text", true),
                on("llm.text", "gemini-2.5-flash-lite", "cheap"),
                on("llm.text", "gemini-2.5-flash", "standard"),
                on("llm.text", "gemini-3.8-flash", "standard"),
                row("llm.text", "gemini-2.5-pro", "gemini", false, false, "premium"));

        assertThat(resolve(new ModelResolveRequest("llm.text", null, null, "gemini-2.5-pro", true),
                defaultDisabled, ALL_READY))
                .isEqualTo(new Resolved("llm.text", "gemini-2.5-flash", "gemini", "text"));

        CatalogSnapshot soleRunnable = snapshot(Map.of("llm.text", true),
                on("llm.text", "gemini-2.5-flash-lite", "cheap"),
                row("llm.text", "gemini-2.5-flash", "gemini", false, false, "standard"));

        assertThat(resolve(new ModelResolveRequest("llm.text", null, null, "gemini-2.5-pro", true),
                soleRunnable, ALL_READY))
                .isEqualTo(new Resolved("llm.text", "gemini-2.5-flash-lite", "gemini", "text"));

        CatalogSnapshot noStandardMultipleRunnable = snapshot(Map.of("llm.text", true),
                on("llm.text", "gemini-2.5-flash-lite", "cheap"),
                on("llm.text", "gemini-2.5-pro", "premium"));

        Refused ambiguous = refused(resolve(
                new ModelResolveRequest("llm.text", null, null, "gemini-2.5-flash", true),
                noStandardMultipleRunnable, ALL_READY));
        assertThat(ambiguous.code()).isEqualTo(Code.AMBIGUOUS);
        assertThat(ambiguous.runnableModelKeys()).containsExactly("gemini-2.5-flash-lite", "gemini-2.5-pro");
    }

    @Test
    void unpinnedRequestWithoutFallbackPolicyPreservesAmbiguousContract() {
        CatalogSnapshot snapshot = snapshot(Map.of("translate", true),
                on("translate", "gemini-2.5-flash", "standard"),
                on("translate", "gemini-2.5-flash-lite", "cheap"));

        Refused viaRequest = refused(resolve(
                new ModelResolveRequest("translate", null, null, null, false), snapshot, ALL_READY));
        Refused viaLegacy = refused(resolve("translate", null, snapshot, ALL_READY));

        assertThat(viaRequest.code()).isEqualTo(Code.AMBIGUOUS);
        assertThat(viaLegacy.code()).isEqualTo(Code.AMBIGUOUS);
        assertThat(viaRequest.runnableModelKeys()).containsExactly("gemini-2.5-flash", "gemini-2.5-flash-lite");
    }

    @Test
    void modelResolveRequestRefusesUnprimedUnknownDisabledAndPinnedFailures() {
        assertThat(refused(resolve(new ModelResolveRequest("llm.text", null, "standard", null, true),
                CatalogSnapshot.unprimed(), ALL_READY)).code()).isEqualTo(Code.CATALOG_UNAVAILABLE);

        CatalogSnapshot disabledCap = snapshot(Map.of("llm.text", false),
                on("llm.text", "gemini-2.5-flash", "standard"));
        assertThat(refused(resolve(new ModelResolveRequest("llm.text", null, "standard", null, true),
                disabledCap, ALL_READY)).code()).isEqualTo(Code.CAPABILITY_DISABLED);

        CatalogSnapshot disabledModel = snapshot(Map.of("llm.text", true),
                row("llm.text", "gemini-2.5-flash", "gemini", false, false, "standard"),
                on("llm.text", "gemini-2.5-pro", "premium"));
        assertThat(refused(resolve(new ModelResolveRequest("llm.text", "gemini-2.5-flash", "premium", null, true),
                disabledModel, ALL_READY)).code()).isEqualTo(Code.DISABLED_MODEL);
        assertThat(refused(resolve(new ModelResolveRequest("llm.text", "unknown-model", null, null, true),
                disabledModel, ALL_READY)).code()).isEqualTo(Code.UNKNOWN_MODEL);

        assertThat(refused(resolve(new ModelResolveRequest("missing", null, null, null, true),
                disabledModel, ALL_READY)).code()).isEqualTo(Code.UNKNOWN_CAPABILITY);

        CatalogSnapshot modelLess = snapshot(Map.of("echo", true));
        assertThat(resolve(new ModelResolveRequest("echo", null, null, null, true), modelLess, ALL_READY))
                .isEqualTo(new ModelLess("echo"));

        CatalogSnapshot noneRunnable = snapshot(Map.of("llm.text", true),
                row("llm.text", "gemini-2.5-flash", "gemini", false, false, "standard"));
        assertThat(refused(resolve(new ModelResolveRequest("llm.text", null, null, null, true),
                noneRunnable, ALL_READY)).code()).isEqualTo(Code.NO_MODEL);
    }
}
