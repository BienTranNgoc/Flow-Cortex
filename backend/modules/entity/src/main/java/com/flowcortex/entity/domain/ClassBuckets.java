package com.flowcortex.entity.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The buckets a list is filtered and counted by. A bundle entity falls in the bucket of its class ({@code product} is
 * an object flagged as one, {@code unknown} has no class); a kind-model entity in the bucket of its kind's class. The SQL
 * fragments are built from these constants alone, so a request value only ever selects one of them.
 */
public enum ClassBuckets {
    CHARACTER(SceneClass.CHARACTER, null),
    LOCATION(SceneClass.LOCATION, null),
    PRODUCT(SceneClass.OBJECT, true),
    OBJECT(SceneClass.OBJECT, false),
    STYLE(SceneClass.STYLE, null),
    BRAND(SceneClass.BRAND, null),
    UNKNOWN(null, null);

    private final SceneClass sceneClass;
    /** {@code true}: only flagged products; {@code false}: only the unflagged; {@code null}: the flag does not matter. */
    private final Boolean product;

    ClassBuckets(SceneClass sceneClass, Boolean product) {
        this.sceneClass = sceneClass;
        this.product = product;
    }

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The bucket whose lower-case wire value is exactly {@code value}. */
    public static Optional<ClassBuckets> parse(String value) {
        return Arrays.stream(values()).filter(bucket -> bucket.wire().equals(value)).findFirst();
    }

    /** The condition on {@code space_entity e} for a bundle entity (the caller adds the version gate via {@link #predicate}). */
    public String bundlePredicate() {
        if (sceneClass == null) {
            return "e.scene_class IS NULL";
        }
        String condition = "e.scene_class = '" + sceneClass.wire() + "'";
        if (product == null) {
            return condition;
        }
        return condition + (product ? " AND e.is_product IS TRUE" : " AND e.is_product IS NOT TRUE");
    }

    /** The kinds whose class falls in this bucket; none for a bucket no kind converts to. */
    public List<EntityKind> kinds() {
        return Arrays.stream(EntityKind.values()).filter(kind -> bucketOf(V1Conversion.classOf(kind)) == this).toList();
    }

    /** The whole condition on {@code space_entity e}: bundle rows by class, kind-model rows by kind. */
    public String predicate() {
        String bundle = "e.bundle_version = 2 AND " + bundlePredicate();
        List<EntityKind> kinds = kinds();
        if (kinds.isEmpty()) {
            return "(" + bundle + ")";
        }
        String kindList = kinds.stream().map(kind -> "'" + kind.wire() + "'").collect(Collectors.joining(", "));
        return "((" + bundle + ") OR (e.bundle_version = 1 AND e.kind IN (" + kindList + ")))";
    }

    /** One {@code count(*) FILTER} per bucket, each aliased by the bucket's wire value, for a select over {@code e}. */
    public static String countsExpression() {
        return Arrays.stream(values())
                .map(bucket -> "count(*) FILTER (WHERE " + bucket.predicate() + ") AS \"" + bucket.wire() + "\"")
                .collect(Collectors.joining(", "));
    }

    private static ClassBuckets bucketOf(V1Conversion.KindClass kindClass) {
        return Arrays.stream(values())
                .filter(bucket -> bucket.sceneClass == kindClass.sceneClass()
                        && (bucket.product == null || bucket.product.equals(Boolean.TRUE.equals(kindClass.isProduct()))))
                .findFirst()
                .orElseThrow();
    }
}
