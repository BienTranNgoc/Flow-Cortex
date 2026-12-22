package com.flowcortex.asset.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.asset.domain.AssetCursor;
import com.flowcortex.asset.domain.AssetQuery.ListQuery;
import com.flowcortex.asset.domain.AssetQuery.Sort;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

class AssetSqlTest {

    private static final Instant MARK = Instant.parse("2026-11-11T10:00:00Z");

    @Test
    void listableItemColumnsForSpaceAndAliasValidation() {
        UUID spaceId = UUID.randomUUID();
        assertThat(AssetSql.listable("a")).isEqualTo("a.space_id = :spaceId AND a.deleted_at IS NULL");
        assertThat(AssetSql.itemColumns("r")).contains("r.id", "r.object_key");
        assertThat(AssetSql.forSpace(spaceId).getValue("spaceId")).isEqualTo(spaceId);

        assertThatThrownBy(() -> AssetSql.listable(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AssetSql.listable("1bad")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AssetSql.listable("a; DROP TABLE space_asset"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void filtersBuildsAllPredicatesAndHonorsWithKindFlag() {
        UUID workflowId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Map<String, List<String>> raw = new LinkedHashMap<>();
        raw.put("kind", List.of("video,image"));
        raw.put("source", List.of("run"));
        raw.put("q", List.of("hero_100%"));
        raw.put("tag", List.of("Sale"));
        raw.put("favorite", List.of("true"));
        raw.put("time", List.of("7d"));
        raw.put("group", List.of("workflow:" + workflowId));
        raw.put("runId", List.of(runId.toString()));
        ListQuery query = ListQuery.parse(raw, MARK);

        MapSqlParameterSource withKindParams = new MapSqlParameterSource();
        String withKindSql = AssetSql.filters(query.filters(), MARK, "a", true, withKindParams);
        assertThat(withKindSql)
                .contains("a.created_at <= :mark")
                .contains("a.kind IN (:kinds)")
                .contains("a.source IN (:sources)")
                .contains("a.title_search LIKE")
                .contains("ft.tag_key = asset_search_fold(:tag)")
                .contains("a.favorite")
                .contains("a.created_at >= :since")
                .contains("a.workflow_id = :groupWorkflow")
                .contains("a.run_id = :runId");
        assertThat(withKindParams.getValue("groupWorkflow")).isEqualTo(workflowId);
        assertThat(withKindParams.getValue("runId")).isEqualTo(runId);

        MapSqlParameterSource withoutKindParams = new MapSqlParameterSource();
        String withoutKindSql = AssetSql.filters(query.filters(), MARK, "a", false, withoutKindParams);
        assertThat(withoutKindSql).doesNotContain("a.kind IN (:kinds)");
    }

    @Test
    void filtersSupportsCustomTimeRangeAndUploadAndDayGroupsAndNoFilters() {
        ListQuery empty = ListQuery.parse(Map.of(), MARK);
        MapSqlParameterSource emptyParams = new MapSqlParameterSource();
        assertThat(AssetSql.filters(empty.filters(), MARK, "a", true, emptyParams))
                .isEqualTo(" AND a.created_at <= :mark");

        ListQuery customUpload = ListQuery.parse(Map.of(
                "time", List.of("custom"),
                "from", List.of("2026-11-01"),
                "to", List.of("2026-11-05"),
                "group", List.of("upload")), MARK);
        MapSqlParameterSource uploadParams = new MapSqlParameterSource();
        String uploadSql = AssetSql.filters(customUpload.filters(), MARK, "a", true, uploadParams);
        assertThat(uploadSql)
                .contains("a.created_at >= :from AND a.created_at < :toExclusive")
                .contains("NOT (a.source = 'run' AND a.workflow_id IS NOT NULL)");

        ListQuery dayGroup = ListQuery.parse(Map.of("group", List.of("day:2026-11-05")), MARK);
        MapSqlParameterSource dayParams = new MapSqlParameterSource();
        String daySql = AssetSql.filters(dayGroup.filters(), MARK, "a", true, dayParams);
        assertThat(daySql).contains("a.created_at >= :dayStart AND a.created_at < :dayEnd");
        assertThat(dayParams.hasValue("dayStart")).isTrue();
        assertThat(dayParams.hasValue("dayEnd")).isTrue();
    }

    @Test
    void orderByAndAfterHandleAllSortsAndNullCursor() {
        assertThat(AssetSql.orderBy(Sort.NEWEST, "a")).isEqualTo("a.created_at DESC, a.id DESC");
        assertThat(AssetSql.orderBy(Sort.OLDEST, "a")).isEqualTo("a.created_at ASC, a.id ASC");
        assertThat(AssetSql.orderBy(Sort.SIZE_DESC, "a")).isEqualTo("a.bytes DESC, a.created_at DESC, a.id DESC");
        assertThat(AssetSql.orderBy(Sort.SIZE_ASC, "a")).isEqualTo("a.bytes ASC, a.created_at ASC, a.id ASC");

        assertThat(AssetSql.after(null, "a", new MapSqlParameterSource())).isEmpty();

        UUID id = UUID.randomUUID();
        for (Sort sort : Sort.values()) {
            ListQuery q = ListQuery.parse(Map.of("sort", List.of(sort.value())), MARK);
            AssetCursor cursor = AssetCursor.after(q, MARK, MARK.minusSeconds(10), id, 500L);
            MapSqlParameterSource params = new MapSqlParameterSource();
            String clause = AssetSql.after(cursor, "a", params);
            if (sort == Sort.NEWEST || sort == Sort.SIZE_DESC) {
                assertThat(clause).contains(" < ");
            } else {
                assertThat(clause).contains(" > ");
            }
            if (sort.bySize()) {
                assertThat(clause).contains("a.bytes");
                assertThat(params.getValue("cursorBytes")).isEqualTo(500L);
            } else {
                assertThat(clause).doesNotContain("a.bytes");
            }
        }
    }
}
