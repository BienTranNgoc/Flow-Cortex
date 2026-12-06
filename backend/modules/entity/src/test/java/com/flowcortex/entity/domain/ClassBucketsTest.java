package com.flowcortex.entity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The seven list buckets, for bundle entities by class and for kind-model entities by the kind's class. */
class ClassBucketsTest {

    @Test
    void parseAcceptsTheSevenBucketsAndRefusesAnythingElse() {
        for (String wire : List.of("character", "location", "product", "object", "style", "brand", "unknown")) {
            assertThat(ClassBuckets.parse(wire)).map(ClassBuckets::wire).contains(wire);
        }
        assertThat(ClassBuckets.parse("animal")).isEqualTo(Optional.empty());
        assertThat(ClassBuckets.parse("Product")).isEqualTo(Optional.empty());
        assertThat(ClassBuckets.parse(null)).isEqualTo(Optional.empty());
        assertThat(ClassBuckets.values()).hasSize(7);
    }

    @Test
    void theBundlePredicateOfEachBucketReadsClassAndProductFlag() {
        assertThat(ClassBuckets.PRODUCT.bundlePredicate()).isEqualTo("e.scene_class = 'object' AND e.is_product IS TRUE");
        assertThat(ClassBuckets.OBJECT.bundlePredicate())
                .isEqualTo("e.scene_class = 'object' AND e.is_product IS NOT TRUE");
        assertThat(ClassBuckets.UNKNOWN.bundlePredicate()).isEqualTo("e.scene_class IS NULL");
        assertThat(ClassBuckets.CHARACTER.bundlePredicate()).isEqualTo("e.scene_class = 'character'");
        assertThat(ClassBuckets.LOCATION.bundlePredicate()).isEqualTo("e.scene_class = 'location'");
        assertThat(ClassBuckets.STYLE.bundlePredicate()).isEqualTo("e.scene_class = 'style'");
        assertThat(ClassBuckets.BRAND.bundlePredicate()).isEqualTo("e.scene_class = 'brand'");
    }

    @Test
    void aKindModelEntityFallsInTheBucketOfItsKindsClass() {
        assertThat(ClassBuckets.PRODUCT.kinds()).containsExactly(EntityKind.PRODUCT);
        assertThat(ClassBuckets.CHARACTER.kinds()).containsExactly(EntityKind.CHARACTER);
        assertThat(ClassBuckets.BRAND.kinds()).containsExactly(EntityKind.BRAND);
        assertThat(ClassBuckets.UNKNOWN.kinds()).containsExactly(EntityKind.VOICE);
        assertThat(ClassBuckets.LOCATION.kinds()).isEmpty();
        assertThat(ClassBuckets.STYLE.kinds()).isEmpty();
        assertThat(ClassBuckets.OBJECT.kinds()).isEmpty();
    }

    @Test
    void everyKindIsInExactlyOneBucket() {
        for (EntityKind kind : EntityKind.values()) {
            long buckets = Arrays.stream(ClassBuckets.values()).filter(bucket -> bucket.kinds().contains(kind)).count();
            assertThat(buckets).as(kind.wire()).isEqualTo(1);
        }
    }

    @Test
    void thePredicateGatesEachShapeOnItsBundleVersion() {
        assertThat(ClassBuckets.PRODUCT.predicate()).isEqualTo("((e.bundle_version = 2 AND e.scene_class = 'object' "
                + "AND e.is_product IS TRUE) OR (e.bundle_version = 1 AND e.kind IN ('product')))");
        assertThat(ClassBuckets.UNKNOWN.predicate()).isEqualTo("((e.bundle_version = 2 AND e.scene_class IS NULL) "
                + "OR (e.bundle_version = 1 AND e.kind IN ('voice')))");
        assertThat(ClassBuckets.LOCATION.predicate()).isEqualTo("(e.bundle_version = 2 AND e.scene_class = 'location')");
    }

    @Test
    void theCountsExpressionHoldsEveryBucketAndNoRequestText() {
        String expression = ClassBuckets.countsExpression();

        for (ClassBuckets bucket : ClassBuckets.values()) {
            assertThat(expression).contains("count(*) FILTER (WHERE " + bucket.predicate() + ") AS \"" + bucket.wire() + "\"");
        }
        assertThat(expression).doesNotContain(":").doesNotContain("?");
        assertThat(expression.split("FILTER", -1)).hasSize(8);
    }
}
