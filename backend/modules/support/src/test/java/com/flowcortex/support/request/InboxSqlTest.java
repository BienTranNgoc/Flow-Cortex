package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.support.request.InboxQuery.AssigneeFilter;
import com.flowcortex.support.request.InboxQuery.CreatedBucket;
import com.flowcortex.support.request.InboxQuery.InboxFilter;
import com.flowcortex.support.request.InboxQuery.Search;
import com.flowcortex.support.request.InboxQuery.Sort;
import com.flowcortex.support.request.InboxSql.Dimension;
import com.flowcortex.support.request.InboxSql.Where;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InboxSqlTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");
    private static final SlaThresholds THRESHOLDS = new SlaThresholds(24, 18, 5, 3);

    @Test
    void emptyFilterProducesBlankWhereAndAndPrefixesWhere() {
        InboxFilter filter = new InboxFilter(null, null, null, null, null, false, Sort.NEWEST, 0, NOW);

        Where where = InboxSql.where(filter, null);

        assertThat(where.sql()).isEmpty();
        assertThat(where.and("assignee_id IS NOT NULL")).isEqualTo(" WHERE assignee_id IS NOT NULL");
    }

    @Test
    void atRiskWithoutThresholdsIsRefused() {
        InboxFilter filter = new InboxFilter(null, null, null, null, null, true, Sort.NEWEST, 0, NOW);

        assertThatThrownBy(() -> InboxSql.where(filter, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SLA thresholds");
    }

    @Test
    void fullFilterBuildsEveryClauseAndBindsParameters() {
        UUID assignee = UUID.randomUUID();
        InboxFilter filter = new InboxFilter("new", "credit", AssigneeFilter.of(assignee), CreatedBucket.WEEK,
                new Search("%42%", 42L), true, Sort.OLDEST, 0, NOW);

        Where where = InboxSql.where(filter, null, THRESHOLDS);

        assertThat(where.sql())
                .startsWith(" WHERE ")
                .contains("status = :status")
                .contains("type = :type")
                .contains("assignee_id = :assignee")
                .contains("created_at > :createdAfter")
                .contains("created_at <= :createdAtOrBefore")
                .contains("(lower(subject) LIKE lower(:pattern) OR number = :number)")
                .contains(InboxSql.AT_RISK);
        assertThat(where.params().getValue("status")).isEqualTo("new");
        assertThat(where.params().getValue("type")).isEqualTo("credit");
        assertThat(where.params().getValue("assignee")).isEqualTo(assignee);
        assertThat(where.params().getValue("pattern")).isEqualTo("%42%");
        assertThat(where.params().getValue("number")).isEqualTo(42L);
        assertThat(where.params().getValue("newCut")).isEqualTo(Timestamp.from(NOW.minus(THRESHOLDS.newLimit())));
        assertThat(where.params().getValue("newWarnCut")).isEqualTo(Timestamp.from(NOW.minus(THRESHOLDS.newWarnCut())));
        assertThat(where.params().getValue("inProgressCut"))
                .isEqualTo(Timestamp.from(NOW.minus(THRESHOLDS.inProgressLimit())));
        assertThat(where.params().getValue("inProgressWarnCut"))
                .isEqualTo(Timestamp.from(NOW.minus(THRESHOLDS.inProgressWarnCut())));
        assertThat(where.and("extra = 1")).endsWith(" AND extra = 1");
    }

    @Test
    void unassignedTextOnlySearchAndOpenEndedCreatedBuckets() {
        InboxFilter today = new InboxFilter(null, null, AssigneeFilter.UNASSIGNED, CreatedBucket.TODAY,
                new Search("%hello%", null), false, Sort.NEWEST, 0, NOW);
        Where todayWhere = InboxSql.where(today, null);

        assertThat(todayWhere.sql())
                .contains("assignee_id IS NULL")
                .contains("created_at > :createdAfter")
                .doesNotContain("createdAtOrBefore")
                .contains("lower(subject) LIKE lower(:pattern)")
                .doesNotContain("OR number = :number");

        InboxFilter older = new InboxFilter(null, null, null, CreatedBucket.OLDER, null, false, Sort.NEWEST, 0, NOW);
        Where olderWhere = InboxSql.where(older, null);

        assertThat(olderWhere.sql())
                .contains("created_at <= :createdAtOrBefore")
                .doesNotContain("createdAfter");
    }

    @Test
    void excludingADimensionDropsOnlyThatDimension() {
        UUID assignee = UUID.randomUUID();
        InboxFilter filter = new InboxFilter("new", "credit", AssigneeFilter.of(assignee), CreatedBucket.TODAY,
                null, false, Sort.NEWEST, 0, NOW);

        assertThat(InboxSql.where(filter, Dimension.STATUS).sql()).doesNotContain("status = :status")
                .contains("type = :type").contains("assignee_id = :assignee").contains("created_at > :createdAfter");
        assertThat(InboxSql.where(filter, Dimension.TYPE).sql()).doesNotContain("type = :type")
                .contains("status = :status");
        assertThat(InboxSql.where(filter, Dimension.ASSIGNEE).sql()).doesNotContain("assignee_id")
                .contains("status = :status");
        assertThat(InboxSql.where(filter, Dimension.CREATED).sql()).doesNotContain("created_at")
                .contains("status = :status");
    }

    @Test
    void orderByAndSlaSummarySelect() {
        assertThat(InboxSql.orderBy(Sort.OLDEST)).isEqualTo(" ORDER BY last_activity_at ASC, number ASC");
        assertThat(InboxSql.orderBy(Sort.NEWEST)).isEqualTo(" ORDER BY last_activity_at DESC, number DESC");
        assertThat(InboxSql.slaSummarySelect()).contains("AS overdue").contains("AS due_soon");
    }
}
