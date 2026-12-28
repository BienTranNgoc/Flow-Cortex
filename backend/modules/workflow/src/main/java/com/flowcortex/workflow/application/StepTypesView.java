package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.PriceRow;
import com.flowcortex.credit.api.PriceTable;
import com.flowcortex.llm.api.CapabilityModels;
import com.flowcortex.llm.api.ModelOption;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * What a member can set on each step type, read in one pass: the params schema, the models and tiers a step may be
 * pinned to, and, while credits are on, the price table. One model read and at most one price read serve every type.
 */
@Component
public class StepTypesView {

    /** The order tiers are listed in; a tier outside it is never listed. */
    static final List<String> TIER_ORDER = List.of("cheap", "standard", "premium", "vn_native");

    private static final Comparator<PriceRow> ROW_ORDER = Comparator
            .comparing(PriceRow::providerKey)
            .thenComparing(PriceRow::modelKey, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(row -> row.unit().wire())
            .thenComparing(row -> dimensionsText(row.dimensions()));

    /**
     * The types whose config needs a {@code model}. It is a pin key, so no schema can name it: the entry says so
     * instead, and a client must make the member choose one.
     */
    static final Set<String> PIN_REQUIRED_TYPES = Set.of(ImageGenStepExecutor.TYPE);

    /** Step types only server-made runs use: the engine runs them, the builder's list does not offer them. */
    static final Set<String> SYSTEM_ONLY = Set.of("timeline_audio", "hear_speech", "clip_frames");

    /**
     * The system-only types that a workflow definition may not name at all. They are free, so a member who could save
     * one would get computing for nothing.
     */
    static final Set<String> NEVER_SAVED = Set.of("hear_speech", "clip_frames");

    /**
     * One step type. {@code prices} is {@code null} while credits are switched off; {@code models} and {@code tiers}
     * are empty for a type no catalog row runs; {@code pinRequired} is true when the config needs a {@code model}.
     */
    public record Entry(String type, StepParamSchema schema, List<ModelOption> models, List<String> tiers,
            PriceTable prices, boolean pinRequired, Files files) {
    }

    /**
     * One file input of a step type. {@code key} is the input key, or the prefix of {@code <key>_1..<key>_<max>} when
     * {@code numbered}; {@code min..max} is the count; {@code kinds} are the accepted file kinds; {@code runUpload} is
     * true when the run's upload fills the slot if no reference is given.
     */
    public record FileSlot(String key, boolean numbered, int min, int max, boolean required, List<String> kinds,
            boolean runUpload) {
    }

    /** One file a step type records, with its kind ({@code video}, {@code audio}, {@code image} or {@code json}). */
    public record FileOutput(String name, String kind) {
    }

    /**
     * The files of a step type. A {@code null} list is "not declared", an empty one "none". {@code source} is true for
     * a remote or ingest step, whose files a file-reading op may take; {@code remoteSourcesOnly} is true for the ops
     * that take files from such sources only.
     */
    public record Files(List<FileSlot> inputs, List<FileOutput> outputs, boolean source, boolean remoteSourcesOnly) {
    }

    /** The files of {@code type}; {@code sources} are the types that are file sources. */
    static Files filesOf(String type, Set<String> sources) {
        return new Files(StepFileInputs.declared(type).orElse(null), StepFileOutputs.outputs(type).orElse(null),
                sources.contains(type), KnownStepTypes.Validator.FILE_READING_TYPES.contains(type));
    }

    private final StepExecutorRegistry registry;
    private final CapabilityModels capabilityModels;
    private final CreditAccounts creditAccounts;

    StepTypesView(StepExecutorRegistry registry, CapabilityModels capabilityModels, CreditAccounts creditAccounts) {
        this.registry = registry;
        this.capabilityModels = capabilityModels;
        this.creditAccounts = creditAccounts;
    }

    /** Every step type a workflow may offer, run by the engine or decided by a person, in natural string order. */
    public List<Entry> list() {
        Set<String> types = new TreeSet<>(registry.knownTypes());
        types.addAll(HumanSteps.TYPES);
        types.removeAll(SYSTEM_ONLY);
        Map<String, List<ModelOption>> models = capabilityModels.runnable(types);
        Map<String, PriceTable> prices = creditAccounts.enabled() ? creditAccounts.priceTables(types) : null;
        Set<String> childTypes = new TreeSet<>(registry.iterateChildTypes());
        Set<String> sources = new TreeSet<>(registry.remoteTypes());
        sources.addAll(registry.ingestTypes());
        List<Entry> entries = new ArrayList<>();
        for (String type : types) {
            List<ModelOption> options = models.getOrDefault(type, List.of()).stream()
                    .sorted(Comparator.comparing(ModelOption::modelKey)).toList();
            StepParamSchema schema = StepParamSchemas.schemaOf(type);
            if (IterateStepConfig.TYPE.equals(type)) {
                schema = withChildTypes(schema, childTypes);
            }
            entries.add(new Entry(type, schema, options, tiersOf(options),
                    prices == null ? null : sorted(prices.get(type)), PIN_REQUIRED_TYPES.contains(type),
                    filesOf(type, sources)));
        }
        return List.copyOf(entries);
    }

    private static List<String> tiersOf(List<ModelOption> options) {
        Set<String> carried = new TreeSet<>();
        options.stream().map(ModelOption::tier).filter(tier -> tier != null).forEach(carried::add);
        return TIER_ORDER.stream().filter(carried::contains).toList();
    }

    private static PriceTable sorted(PriceTable table) {
        if (table == null) {
            return null;
        }
        return new PriceTable(table.estimatorKind(), table.rows().stream().sorted(ROW_ORDER).toList(),
                table.creditsPerRun());
    }

    /** Dimensions as text in key order, so rows that differ only there still sort the same way every time. */
    private static String dimensionsText(Map<String, Object> dimensions) {
        return dimensions == null ? "" : new TreeMap<>(dimensions).toString();
    }

    /**
     * The iterate schema with the {@code child.type} choices narrowed to the types the engine has registered; the
     * closed list stays when none is registered, because a choice cannot be empty.
     */
    private static StepParamSchema withChildTypes(StepParamSchema schema, Set<String> childTypes) {
        if (!schema.declared() || childTypes.isEmpty()) {
            return schema;
        }
        List<ParamField> fields = schema.fields().stream().map(field -> "child".equals(field.key())
                ? withFields(field, field.fields().stream().map(inner -> "type".equals(inner.key())
                        ? withChoices(inner, List.copyOf(childTypes)) : inner).toList())
                : field).toList();
        return new StepParamSchema(schema.declared(), schema.closed(), fields);
    }

    private static ParamField withChoices(ParamField field, List<String> choices) {
        return new ParamField(field.key(), field.kind(), field.required(), choices, field.min(), field.max(),
                field.maxLength(), field.maxItems(), field.defaultValue(), field.closed(), field.fields());
    }

    private static ParamField withFields(ParamField field, List<ParamField> fields) {
        return new ParamField(field.key(), field.kind(), field.required(), field.choices(), field.min(), field.max(),
                field.maxLength(), field.maxItems(), field.defaultValue(), field.closed(), fields);
    }
}
