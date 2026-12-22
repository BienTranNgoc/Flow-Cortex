package com.flowcortex.entity.domain;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The functions an item can play, as lookup. Only the class, the code and the value type are compared, never a
 * label. Rows are ordered by class, then {@code sort}, then code.
 */
public final class ItemFunctionCatalog {

    /** One catalog row: a function of one class, the value types it takes and whether it marks a voice. */
    public record Row(SceneClass sceneClass, String code, Set<ValueType> valueTypes, boolean voice, int sort) {

        public Row {
            valueTypes = Collections.unmodifiableSet(EnumSet.copyOf(valueTypes));
        }
    }

    private static final Comparator<Row> ORDER = Comparator.comparing(Row::sceneClass)
            .thenComparingInt(Row::sort)
            .thenComparing(Row::code);

    private final List<Row> rows;

    public ItemFunctionCatalog(Collection<Row> rows) {
        this.rows = rows.stream().sorted(ORDER).toList();
    }

    public List<Row> all() {
        return rows;
    }

    /** True when some class has a function with this code. */
    public boolean exists(String code) {
        return rows.stream().anyMatch(row -> row.code().equals(code));
    }

    /**
     * The refusal of {@code code} for an item of {@code valueType}: unknown when no class has it for that value type,
     * a class mismatch when the entity has a class and this class has no such function. Empty when it fits.
     */
    public Optional<ItemErrorCode> check(String code, ValueType valueType, SceneClass sceneClass) {
        List<Row> fitting = rows.stream()
                .filter(row -> row.code().equals(code) && row.valueTypes().contains(valueType))
                .toList();
        if (fitting.isEmpty()) {
            return Optional.of(ItemErrorCode.FUNCTION_UNKNOWN);
        }
        if (sceneClass != null && fitting.stream().noneMatch(row -> row.sceneClass() == sceneClass)) {
            return Optional.of(ItemErrorCode.FUNCTION_CLASS_MISMATCH);
        }
        return Optional.empty();
    }
}
