package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.AdapterStatus;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolution.Code;
import com.flowcortex.llm.api.ModelResolution.ModelLess;
import com.flowcortex.llm.api.ModelResolution.Refused;
import com.flowcortex.llm.api.ModelResolution.Resolved;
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
        return new ModelRow(capability, modelKey, providerKey, "text", enabled, notImplemented);
    }

    private static ModelRow on(String capability, String modelKey) {
        return row(capability, modelKey, "gemini", true, false);
    }

    private static CatalogSnapshot snapshot(Map<String, Boolean> capabilities, ModelRow... rows) {
        return CatalogSnapshot.of(capabilities, List.of(rows));
    }

    private static ModelResolution resolve(String capability, String pin, CatalogSnapshot snapshot,
            Function<ModelRow, AdapterStatus> readiness) {
        return ModelResolver.resolve(capability, pin, snapshot, readiness);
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
}
