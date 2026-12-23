package com.flowcortex.workflow.application.compute;

import java.util.List;

/**
 * What to do with a table, in this order: keep the rows every filter accepts, add the computed column, group with
 * totals, sort, and keep the first {@code limit} rows. An empty list, {@code null} computed column or a limit of 0
 * leaves that part out.
 */
public record TableQuery(List<Filter> filters, Computed computed, List<String> groupBy, List<Aggregate> aggregates,
        List<Sort> sort, int limit) {

    /** How a cell is compared with the filter's value; the wire names are the step's config choices. */
    public enum Op {
        EQ, NEQ, GT, GTE, LT, LTE, CONTAINS, EMPTY, NOT_EMPTY;

        /** Whether the filter needs a value to compare with. */
        public boolean needsValue() {
            return this != EMPTY && this != NOT_EMPTY;
        }
    }

    /** The total of one column over the rows of a group. */
    public enum Fn {
        SUM, AVERAGE, COUNT, MIN, MAX
    }

    public record Filter(String column, Op op, String value) {
    }

    public record Computed(String name, Expression expression) {
    }

    /** {@code column} may be {@code null} only for a count, which then counts rows instead of filled cells. */
    public record Aggregate(String column, Fn fn, String name) {
    }

    public record Sort(String column, boolean descending) {
    }

    public TableQuery {
        filters = List.copyOf(filters);
        groupBy = List.copyOf(groupBy);
        aggregates = List.copyOf(aggregates);
        sort = List.copyOf(sort);
    }

    boolean groups() {
        return !groupBy.isEmpty() || !aggregates.isEmpty();
    }
}
