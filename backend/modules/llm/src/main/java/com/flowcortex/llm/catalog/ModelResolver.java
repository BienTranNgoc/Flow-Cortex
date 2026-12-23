package com.flowcortex.llm.catalog;

import com.flowcortex.llm.api.AdapterStatus;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolution.Code;
import com.flowcortex.llm.api.ModelResolution.ModelLess;
import com.flowcortex.llm.api.ModelResolution.Refused;
import com.flowcortex.llm.api.ModelResolution.Resolved;
import com.flowcortex.llm.api.ModelResolveRequest;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Picks the model row that serves a capability, with no implicit fallback: without a pin exactly one runnable
 * row is chosen and several are refused; a pin is honoured or refused, never replaced by another row, except
 * that a {@code cheap} tier with nothing runnable is served by a free local default model. Pure: the snapshot and
 * the readiness of each row's provider come in as arguments.
 */
final class ModelResolver {

    private ModelResolver() {
    }

    /** A row runs when it is enabled, implemented and its adapter is ready. The one rule for every list. */
    static boolean runnable(ModelRow row, Function<ModelRow, AdapterStatus> readiness) {
        return row.enabled() && !row.notImplemented() && readiness.apply(row) == AdapterStatus.READY;
    }

    /** Model keys of the runnable rows, ascending; empty when the capability is unknown or switched off. */
    static List<String> runnableKeys(String capability, CatalogSnapshot snapshot,
            Function<ModelRow, AdapterStatus> readiness) {
        if (!Boolean.TRUE.equals(snapshot.capabilityOn().get(capability))) {
            return List.of();
        }
        return snapshot.rows(capability).stream().filter(row -> runnable(row, readiness)).map(ModelRow::modelKey)
                .toList();
    }

    static ModelResolution resolve(String capability, String pin, CatalogSnapshot snapshot,
            Function<ModelRow, AdapterStatus> readiness) {
        if (!snapshot.primed()) {
            return refused(Code.CATALOG_UNAVAILABLE, capability);
        }
        Boolean on = snapshot.capabilityOn().get(capability);
        if (on == null) {
            return refused(Code.UNKNOWN_CAPABILITY, capability);
        }
        if (!on) {
            return refused(Code.CAPABILITY_DISABLED, capability);
        }
        List<ModelRow> rows = snapshot.rows(capability);
        List<ModelRow> runnable = rows.stream().filter(row -> runnable(row, readiness)).toList();
        List<String> keys = runnable.stream().map(ModelRow::modelKey).toList();
        if (pin != null) {
            return resolvePinned(capability, pin, rows, keys, readiness);
        }
        if (rows.isEmpty()) {
            return new ModelLess(capability);
        }
        if (runnable.isEmpty()) {
            return new Refused(Code.NO_MODEL, capability, keys);
        }
        return runnable.size() == 1 ? resolved(runnable.get(0)) : new Refused(Code.AMBIGUOUS, capability, keys);
    }

    static ModelResolution resolve(ModelResolveRequest request, CatalogSnapshot snapshot,
            Function<ModelRow, AdapterStatus> readiness) {
        String capability = request.capability();
        if (!snapshot.primed()) {
            return refused(Code.CATALOG_UNAVAILABLE, capability);
        }
        Boolean on = snapshot.capabilityOn().get(capability);
        if (on == null) {
            return refused(Code.UNKNOWN_CAPABILITY, capability);
        }
        if (!on) {
            return refused(Code.CAPABILITY_DISABLED, capability);
        }
        List<ModelRow> rows = snapshot.rows(capability);
        List<ModelRow> runnable = rows.stream().filter(row -> runnable(row, readiness)).toList();
        List<String> keys = runnable.stream().map(ModelRow::modelKey).toList();
        if (request.modelPin() != null) {
            return resolvePinned(capability, request.modelPin(), rows, keys, readiness);
        }
        if (request.tierPin() != null) {
            return runnable.stream()
                    .filter(row -> request.tierPin().equals(row.tier()))
                    .findFirst()
                    .or(() -> freeDefaultForCheap(request, runnable))
                    .<ModelResolution>map(ModelResolver::resolved)
                    .orElseGet(() -> new Refused(Code.NO_MODEL_IN_TIER, capability, keys));
        }
        if (rows.isEmpty()) {
            return new ModelLess(capability);
        }
        if (runnable.isEmpty()) {
            return new Refused(Code.NO_MODEL, capability, keys);
        }
        if (request.defaultModelKey() != null) {
            ModelRow preferred = runnable.stream()
                    .filter(row -> request.defaultModelKey().equals(row.modelKey()))
                    .findFirst()
                    .orElse(null);
            if (preferred != null) {
                return resolved(preferred);
            }
        }
        if (request.fallbackToStandardTier()) {
            ModelRow standard = runnable.stream()
                    .filter(row -> "standard".equals(row.tier()))
                    .findFirst()
                    .orElse(null);
            if (standard != null) {
                return resolved(standard);
            }
        }
        return runnable.size() == 1 ? resolved(runnable.get(0)) : new Refused(Code.AMBIGUOUS, capability, keys);
    }

    /**
     * The default model for a {@code cheap} pin whose tier has no runnable row, when that default runs on the
     * operator's own Ollama. A default at a paid provider never stands in: the step asked for the cheap price.
     */
    private static Optional<ModelRow> freeDefaultForCheap(ModelResolveRequest request, List<ModelRow> runnable) {
        if (!request.fallbackToStandardTier() || !"cheap".equals(request.tierPin())) {
            return Optional.empty();
        }
        return runnable.stream()
                .filter(row -> "ollama".equals(row.providerKey())
                        && row.modelKey().equals(request.defaultModelKey()))
                .findFirst();
    }

    private static ModelResolution resolvePinned(String capability, String pin, List<ModelRow> rows,
            List<String> runnableKeys, Function<ModelRow, AdapterStatus> readiness) {
        ModelRow row = rows.stream().filter(candidate -> candidate.modelKey().equals(pin)).findFirst().orElse(null);
        if (row == null) {
            return new Refused(Code.UNKNOWN_MODEL, capability, runnableKeys);
        }
        if (row.notImplemented()) {
            return new Refused(Code.NOT_IMPLEMENTED, capability, runnableKeys);
        }
        if (readiness.apply(row) != AdapterStatus.READY) {
            return new Refused(Code.PROVIDER_UNAVAILABLE, capability, runnableKeys);
        }
        if (!row.enabled()) {
            return new Refused(Code.DISABLED_MODEL, capability, runnableKeys);
        }
        return resolved(row);
    }

    private static Refused refused(Code code, String capability) {
        return new Refused(code, capability, List.of());
    }

    private static Resolved resolved(ModelRow row) {
        return new Resolved(row.capability(), row.modelKey(), row.providerKey(), row.mode());
    }
}
